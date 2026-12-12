package com.mera.aistudio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Commits the project into a repository using the GitHub REST API. */
final class GitHub {
    interface Progress { void update(String message); }

    private final String token, api;

    GitHub(String token) { this(token, "https://api.github.com"); }

    GitHub(String token, String api) {
        this.token = token.trim();
        this.api = api;
    }

    private Http.Result raw(String method, String path, JSONObject body) throws IOException {
        return Http.send(method, api + path, body == null ? null : body.toString(),
                "Authorization", "Bearer " + token,
                "Accept", "application/vnd.github+json",
                "X-GitHub-Api-Version", "2022-11-28",
                "User-Agent", "AIStudio-Android");
    }

    private JSONObject ok(Http.Result r, String what) throws Exception {
        if (r.code >= 200 && r.code < 300) return new JSONObject(r.body);
        String msg = r.body.length() > 300 ? r.body.substring(0, 300) : r.body;
        String hint = r.code == 401 ? "\nToken गलत है या expire हो गया।"
                : r.code == 403 || r.code == 404 ? "\nToken की permission देखें (repo और workflow)।" : "";
        throw new IOException(what + " नहीं हुआ (" + r.code + "): " + msg + hint);
    }

    private JSONObject call(String method, String path, JSONObject body, String what) throws Exception {
        return ok(raw(method, path, body), what);
    }

    /** "name" becomes "me/name". */
    String fullName(String repo) throws Exception {
        repo = repo.trim().replace("https://github.com/", "");
        if (repo.endsWith("/")) repo = repo.substring(0, repo.length() - 1);
        if (repo.endsWith(".git")) repo = repo.substring(0, repo.length() - 4);
        if (!repo.matches("([A-Za-z0-9-]+/)?[A-Za-z0-9._-]+") || repo.endsWith("..")) {
            throw new IOException("Repo का नाम गलत है (सिर्फ़ अंग्रेज़ी अक्षर, अंक, - _ .)");
        }
        if (repo.contains("/")) return repo;
        return call("GET", "/user", null, "GitHub login").getString("login") + "/" + repo;
    }

    static final class Build {
        String message;
        String errors;      // null unless the build failed
    }

    /** Result of the latest GitHub Actions run, with the error lines if it failed. */
    Build lastBuild(String repoName) throws Exception {
        String path = "/repos/" + fullName(repoName) + "/actions";
        JSONArray runs = call("GET", path + "/runs?per_page=1", null, "Build देखना").getJSONArray("workflow_runs");
        Build b = new Build();
        if (runs.length() == 0) {
            b.message = "इस repo में अभी कोई build नहीं है। AI से कहें: \"APK build वाली workflow जोड़ो\" और फिर GitHub पर भेजें।";
            return b;
        }
        JSONObject run = runs.getJSONObject(0);
        String url = run.getString("html_url");
        if (!run.getString("status").equals("completed")) {
            b.message = "⏳ Build अभी चल रही है, थोड़ी देर में फिर जाँचें।\n" + url;
            return b;
        }
        if (run.getString("conclusion").equals("success")) {
            b.message = "✅ Build पास हो गई। APK यहाँ से डाउनलोड करें (Artifacts में):\n" + url;
            return b;
        }
        b.message = "❌ Build fail हुई:\n" + url;
        StringBuilder errors = new StringBuilder();
        JSONArray jobs = call("GET", path + "/runs/" + run.getString("id").replace(".0", "") + "/jobs",
                null, "Build के job पढ़ना").getJSONArray("jobs");
        for (int i = 0; i < jobs.length(); i++) {
            JSONObject job = jobs.getJSONObject(i);
            if (!"failure".equals(job.optString("conclusion"))) continue;
            Http.Result log = raw("GET", path + "/jobs/" + job.getString("id").replace(".0", "") + "/logs", null);
            // the log lives on another server: fetch it without the token
            if (log.code == 302 && log.location != null) log = Http.send("GET", log.location, null);
            if (log.code == 200) errors.append(errorLines(log.body));
        }
        b.errors = errors.length() == 0 ? "(log में error नहीं मिला: " + url + ")" : errors.toString();
        return b;
    }

    /** The useful part of a build log: error lines and what follows them. */
    static String errorLines(String log) {
        StringBuilder out = new StringBuilder();
        int follow = 0;
        for (String line : log.split("\r?\n")) {
            line = line.replaceFirst("^\\d{4}-\\d\\d-\\d\\dT[0-9:.]+Z ", "");
            if (line.matches("(?i).*(error:|^e: |what went wrong|failed|exception:|##\\[error\\]).*")) follow = 6;
            if (follow > 0) {
                follow--;
                out.append(line).append('\n');
            }
        }
        return out.length() > 6000 ? out.substring(0, 6000) : out.toString();
    }

    static String blobSha(byte[] data) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-1");
        d.update(("blob " + data.length + "\0").getBytes(StandardCharsets.UTF_8));
        StringBuilder s = new StringBuilder();
        for (byte b : d.digest(data)) s.append(String.format("%02x", b & 0xff));
        return s.toString();
    }

    /** Creates the repo if needed, then commits new and changed files. Other files in the repo stay. */
    String push(Project project, String repoName, boolean privateRepo, Progress progress) throws Exception {
        List<String> files = project.files();
        Set<String> deleted = project.deleted();
        if (files.isEmpty() && deleted.isEmpty()) throw new IOException("भेजने के लिए कोई फ़ाइल नहीं है");

        String full = fullName(repoName);
        String path = "/repos/" + full;
        Http.Result found = raw("GET", path, null);
        JSONObject repo;
        if (found.code == 404) {
            String me = call("GET", "/user", null, "GitHub login").getString("login");
            String[] parts = full.split("/");
            progress.update("नई repository बना रहा हूँ: " + full);
            repo = call("POST", parts[0].equalsIgnoreCase(me) ? "/user/repos" : "/orgs/" + parts[0] + "/repos",
                    new JSONObject().put("name", parts[1]).put("private", privateRepo).put("auto_init", true),
                    "Repository बनाना");
        } else {
            repo = ok(found, "Repository खोलना");
        }
        String branch = repo.getString("default_branch");

        Http.Result ref = raw("GET", path + "/git/ref/heads/" + branch, null);
        if (ref.code == 404 || ref.code == 409) {       // repository has no commit yet
            call("PUT", path + "/contents/README.md", new JSONObject().put("message", "Start")
                    .put("content", Base64.getEncoder().encodeToString("# Project\n".getBytes(StandardCharsets.UTF_8))),
                    "पहला commit");
            ref = raw("GET", path + "/git/ref/heads/" + branch, null);
        }
        String head = ok(ref, "Branch पढ़ना").getJSONObject("object").getString("sha");
        String baseTree = call("GET", path + "/git/commits/" + head, null, "Commit पढ़ना")
                .getJSONObject("tree").getString("sha");

        Map<String, JSONObject> remote = new HashMap<>();
        JSONArray old = call("GET", path + "/git/trees/" + baseTree + "?recursive=1", null, "फ़ाइल list पढ़ना")
                .getJSONArray("tree");
        for (int i = 0; i < old.length(); i++) {
            JSONObject o = old.getJSONObject(i);
            if (o.getString("type").equals("blob")) remote.put(o.getString("path"), o);
        }

        JSONArray tree = new JSONArray();
        int done = 0, skipped = 0;
        for (String f : files) {
            done++;
            if (Project.isSecret(f)) { skipped++; continue; }
            byte[] data = project.read(f);
            JSONObject before = remote.get(f);
            if (before != null && before.getString("sha").equals(blobSha(data))) continue;
            progress.update("अपलोड " + done + "/" + files.size() + ": " + f);
            String sha = call("POST", path + "/git/blobs", new JSONObject()
                    .put("content", Base64.getEncoder().encodeToString(data)).put("encoding", "base64"),
                    f + " अपलोड").getString("sha");
            String mode = before != null ? before.getString("mode")
                    : f.equals("gradlew") || f.endsWith(".sh") ? "100755" : "100644";
            tree.put(new JSONObject().put("path", f).put("mode", mode).put("type", "blob").put("sha", sha));
        }
        for (String f : deleted) {
            if (remote.containsKey(f)) {
                tree.put(new JSONObject().put("path", f).put("mode", remote.get(f).getString("mode"))
                        .put("type", "blob").put("sha", JSONObject.NULL));
            }
        }
        String note = skipped > 0 ? "\n(" + skipped + " private फ़ाइलें नहीं भेजीं)" : "";
        if (tree.length() == 0) {
            project.saveDeleted(new LinkedHashSet<>());
            return "GitHub पर पहले से सब कुछ नया है: https://github.com/" + full + note;
        }

        String newTree = call("POST", path + "/git/trees",
                new JSONObject().put("base_tree", baseTree).put("tree", tree), "Tree बनाना").getString("sha");
        String commit = call("POST", path + "/git/commits", new JSONObject()
                .put("message", "AI Studio update (" + tree.length() + " files)")
                .put("tree", newTree).put("parents", new JSONArray().put(head)), "Commit").getString("sha");
        call("PATCH", path + "/git/refs/heads/" + branch,
                new JSONObject().put("sha", commit), "Branch update");
        project.saveDeleted(new LinkedHashSet<>());
        return "✅ " + tree.length() + " बदलाव GitHub पर भेज दिए: https://github.com/" + full + note;
    }
}
