package com.mera.aistudio;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** The unzipped project that the chat works on. */
final class Project {
    private static final int MAX_FILES = 3000;
    private static final long MAX_BYTES = 150L * 1024 * 1024;
    private static final int MAX_CONTEXT = 300_000;

    final File root;
    private final File deletedList;

    Project(File base) {
        root = new File(base, "project");
        deletedList = new File(base, "deleted.txt");
        root.mkdirs();
    }

    /** Cleans a path; returns null if it could escape the project or is junk. */
    static String safePath(String p) {
        if (p == null) return null;
        p = p.replace('\\', '/').trim();
        while (p.startsWith("./")) p = p.substring(2);
        if (p.isEmpty() || p.startsWith("/") || p.endsWith("/")) return null;
        for (String part : p.split("/")) {
            if (part.isEmpty() || part.equals("..") || part.equals(".") || part.equals(".git")
                    || part.equals("__MACOSX") || part.equals(".DS_Store")) return null;
        }
        return p;
    }

    List<String> files() {
        List<String> out = new ArrayList<>();
        walk(root, "", out);
        Collections.sort(out);
        return out;
    }

    private void walk(File dir, String prefix, List<String> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) walk(f, prefix + f.getName() + "/", out);
            else out.add(prefix + f.getName());
        }
    }

    byte[] read(String path) throws IOException {
        return Files.readAllBytes(new File(root, path).toPath());
    }

    void write(String path, byte[] data) throws IOException {
        File f = new File(root, path);
        File dir = f.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("फ़ोल्डर नहीं बना: " + path);
        Files.write(f.toPath(), data);
        Set<String> d = deleted();
        if (d.remove(path)) saveDeleted(d);
    }

    boolean delete(String path) throws IOException {
        File f = new File(root, path);
        if (!f.isFile() || !f.delete()) return false;
        Set<String> d = deleted();
        d.add(path);
        saveDeleted(d);
        return true;
    }

    /** Files the AI removed, so that the next GitHub push removes them too. */
    Set<String> deleted() throws IOException {
        Set<String> s = new LinkedHashSet<>();
        if (deletedList.isFile()) s.addAll(Files.readAllLines(deletedList.toPath(), StandardCharsets.UTF_8));
        return s;
    }

    void saveDeleted(Set<String> s) throws IOException {
        Files.write(deletedList.toPath(), s, StandardCharsets.UTF_8);
    }

    void clear() {
        wipe(root);
        root.mkdirs();
        deletedList.delete();
    }

    private static void wipe(File f) {
        File[] list = f.listFiles();
        if (list != null) for (File c : list) wipe(c);
        f.delete();
    }

    /** Replaces the project with the zip's content. A single wrapping folder is removed. */
    int unzip(InputStream in) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        long total = 0;
        try (ZipInputStream z = new ZipInputStream(in)) {
            byte[] buf = new byte[8192];
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                String path = safePath(e.getName());
                if (e.isDirectory() || path == null) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                for (int n; (n = z.read(buf)) > 0; ) {
                    total += n;
                    if (total > MAX_BYTES) throw new IOException("ज़िप बहुत बड़ी है (150MB से ज़्यादा)");
                    out.write(buf, 0, n);
                }
                entries.put(path, out.toByteArray());
                if (entries.size() > MAX_FILES) throw new IOException("ज़िप में 3000 से ज़्यादा फ़ाइलें हैं");
            }
        }
        if (entries.isEmpty()) throw new IOException("ज़िप खाली है या खुल नहीं पाई");

        String first = entries.keySet().iterator().next();
        int slash = first.indexOf('/');
        String wrapper = slash < 0 ? "" : first.substring(0, slash + 1);
        if (wrapper.equals(".github/")) wrapper = "";
        for (String p : entries.keySet()) if (!p.startsWith(wrapper)) { wrapper = ""; break; }

        clear();
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            write(e.getKey().substring(wrapper.length()), e.getValue());
        }
        return entries.size();
    }

    void zip(OutputStream out) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            for (String p : files()) {
                z.putNextEntry(new ZipEntry(p));
                z.write(read(p));
                z.closeEntry();
            }
        }
    }

    /** Private files that must never leave the phone (AI or GitHub). */
    static boolean isSecret(String path) {
        String n = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        return n.equals(".env") || n.startsWith(".env.") && !n.endsWith("example")
                || n.equals("local.properties") || n.equals("keystore.properties")
                || n.endsWith(".jks") || n.endsWith(".keystore") || n.endsWith(".pem");
    }

    private static String asText(byte[] data) {
        for (byte b : data) if (b == 0) return null;
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** Text of the project for the AI. Paths whose content is not included go into hidden. */
    String context(Set<String> hidden) throws IOException { return context(hidden, MAX_CONTEXT); }

    String context(Set<String> hidden, int limit) throws IOException {
        List<String> all = files();
        if (all.isEmpty()) return "(प्रोजेक्ट अभी खाली है)";
        StringBuilder body = new StringBuilder();
        StringBuilder names = new StringBuilder();
        for (String p : all) {
            File f = new File(root, p);
            String text = isSecret(p) || f.length() > limit ? null : asText(read(p));
            if (text == null || body.length() + text.length() > limit) {
                hidden.add(p);
                names.append(p).append('\n');
            } else {
                body.append("<file path=\"").append(p).append("\">\n").append(text).append("\n</file>\n");
            }
        }
        if (names.length() > 0) {
            body.append("\nThese files exist but their content is NOT shown (do not overwrite them):\n").append(names);
        }
        return body.toString();
    }

    static final class Reply {
        String text = "";
        String pushRepo;                 // null = no push asked
        final List<String> log = new ArrayList<>();
    }

    private static final Pattern FILE = Pattern.compile(
            "^[ \\t]*<file path=\"([^\"\\n]+)\">[ \\t]*\\r?\\n(.*?)^[ \\t]*</file>[ \\t]*$",
            Pattern.DOTALL | Pattern.MULTILINE);
    private static final Pattern DELETE = Pattern.compile("<delete path=\"([^\"\\n]+)\"\\s*/>");
    private static final Pattern PUSH = Pattern.compile("<push(?:\\s+repo=\"([^\"\\n]*)\")?\\s*/>");

    /** Applies the AI's file blocks to the project and returns what is left to show in chat. */
    Reply apply(String answer, Set<String> hidden) throws IOException {
        Reply r = new Reply();
        StringBuffer rest = new StringBuffer();
        Matcher m = FILE.matcher(answer);
        while (m.find()) {
            String path = safePath(m.group(1));
            if (path == null) {
                r.log.add("⚠️ गलत path छोड़ा: " + m.group(1));
            } else if (hidden.contains(path)) {
                r.log.add("⚠️ नहीं बदला (AI ने यह फ़ाइल देखी नहीं थी): " + path);
            } else {
                boolean existed = new File(root, path).isFile();
                write(path, m.group(2).getBytes(StandardCharsets.UTF_8));
                r.log.add((existed ? "✏️ बदली: " : "➕ नई: ") + path);
            }
            m.appendReplacement(rest, "");
        }
        m.appendTail(rest);
        String text = rest.toString();

        if (text.contains("<file path=\"")) {
            text = text.substring(0, text.indexOf("<file path=\""));
            r.log.add("⚠️ AI का जवाब बीच में कट गया, आख़िरी फ़ाइल सेव नहीं की। \"बाकी फ़ाइलें भेजो\" लिखें।");
        }
        m = DELETE.matcher(text);
        while (m.find()) {
            String path = safePath(m.group(1));
            if (path != null && delete(path)) r.log.add("🗑️ हटाई: " + path);
        }
        m = PUSH.matcher(text);
        if (m.find()) r.pushRepo = m.group(1) == null ? "" : m.group(1).trim();
        r.text = PUSH.matcher(DELETE.matcher(text).replaceAll("")).replaceAll("").trim();
        return r;
    }
}
