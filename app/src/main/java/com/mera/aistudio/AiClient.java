package com.mera.aistudio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Talks to Gemini, Anthropic, or any OpenAI compatible API. */
final class AiClient {
    static final int GEMINI = 0, OPENAI = 1, ANTHROPIC = 2, PUTER = 3,
            OPENROUTER = 4, GROQ = 5, MISTRAL = 6, CEREBRAS = 7, DEEPSEEK = 8, NVIDIA = 9, POLLINATIONS = 10;
    static final String[] NAMES = {"Google Gemini", "OpenAI / कोई भी दूसरी API", "Anthropic Claude",
            "Puter (free allowance)", "OpenRouter", "Groq", "Mistral", "Cerebras", "DeepSeek", "NVIDIA",
            "Pollinations (बिना key, बहुत सीमित)"};
    static final String[] BASES = {
            "https://generativelanguage.googleapis.com/v1beta",
            "https://api.openai.com/v1",
            "https://api.anthropic.com/v1",
            "https://api.puter.com/puterai/openai/v1",
            "https://openrouter.ai/api/v1",
            "https://api.groq.com/openai/v1",
            "https://api.mistral.ai/v1",
            "https://api.cerebras.ai/v1",
            "https://api.deepseek.com/v1",
            "https://integrate.api.nvidia.com/v1",
            "https://text.pollinations.ai/openai"};
    /** Where to create a key; empty = none. */
    static final String[] KEY_PAGES = {
            "https://aistudio.google.com/apikey",
            "https://platform.openai.com/api-keys",
            "https://console.anthropic.com/settings/keys",
            "https://puter.com/dashboard",
            "https://openrouter.ai/keys",
            "https://console.groq.com/keys",
            "https://console.mistral.ai/api-keys",
            "https://cloud.cerebras.ai",
            "https://platform.deepseek.com/api_keys",
            "https://build.nvidia.com",
            ""};

    final int type;
    final String key, model, base;

    AiClient(int type, String key, String model, String base) {
        this.type = type;
        this.key = key.trim();
        this.model = model.trim();
        String b = base.trim().isEmpty() ? BASES[type] : base.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        this.base = b;
    }

    static final class Message {
        final boolean user;
        final String text;
        final byte[] jpeg;      // attached photo, may be null
        Message(boolean user, String text) { this(user, text, null); }
        Message(boolean user, String text, byte[] jpeg) { this.user = user; this.text = text; this.jpeg = jpeg; }
        String data() { return java.util.Base64.getEncoder().encodeToString(jpeg); }
    }

    private JSONObject call(String method, String path, JSONObject body) throws Exception {
        if (!base.startsWith("https://")) throw new IOException("Base URL https:// से शुरू होना चाहिए");
        String[] headers;
        if (type == GEMINI) headers = new String[]{"x-goog-api-key", key};
        else if (type == ANTHROPIC) headers = new String[]{"x-api-key", key, "anthropic-version", "2023-06-01"};
        else if (type == POLLINATIONS) headers = new String[0];
        else headers = new String[]{"Authorization", "Bearer " + key};
        Http.Result r = Http.send(method, base + path, body == null ? null : body.toString(), headers);
        if (r.code < 200 || r.code >= 300) {
            String msg = r.body.length() > 600 ? r.body.substring(0, 600) : r.body;
            throw new IOException("API error " + r.code + ": " + msg);
        }
        return new JSONObject(r.body);
    }

    String chat(String system, List<Message> messages) throws Exception {
        JSONArray list = new JSONArray();
        if (type == GEMINI) {
            for (Message m : messages) {
                JSONArray parts = new JSONArray().put(new JSONObject().put("text", m.text));
                if (m.jpeg != null) parts.put(new JSONObject().put("inlineData",
                        new JSONObject().put("mimeType", "image/jpeg").put("data", m.data())));
                list.put(new JSONObject().put("role", m.user ? "user" : "model").put("parts", parts));
            }
            JSONObject body = new JSONObject().put("contents", list).put("systemInstruction",
                    new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))));
            String name = model.startsWith("models/") ? model.substring(7) : model;
            JSONObject res = call("POST", "/models/" + URLEncoder.encode(name, "UTF-8") + ":generateContent", body);
            JSONArray candidates = res.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) throw new IOException("Gemini ने कोई जवाब नहीं दिया: " + res);
            JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
            return joinText(content == null ? null : content.optJSONArray("parts"));
        }
        if (type != ANTHROPIC) list.put(new JSONObject().put("role", "system").put("content", system));
        for (Message m : messages) {
            Object content = m.text;
            if (m.jpeg != null) {
                JSONObject image = type == ANTHROPIC
                        ? new JSONObject().put("type", "image").put("source", new JSONObject()
                                .put("type", "base64").put("media_type", "image/jpeg").put("data", m.data()))
                        : new JSONObject().put("type", "image_url").put("image_url",
                                new JSONObject().put("url", "data:image/jpeg;base64," + m.data()));
                content = new JSONArray().put(new JSONObject().put("type", "text").put("text", m.text)).put(image);
            }
            list.put(new JSONObject().put("role", m.user ? "user" : "assistant").put("content", content));
        }
        JSONObject body = new JSONObject().put("model", model).put("messages", list);
        if (type == ANTHROPIC) {
            body.put("system", system).put("max_tokens", 16000);
            return joinText(call("POST", "/messages", body).optJSONArray("content"));
        }
        JSONObject res = call("POST", type == POLLINATIONS ? "" : "/chat/completions", body);
        JSONObject msg = res.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
        if (msg.isNull("content")) throw new IOException("AI ने खाली जवाब दिया");
        return msg.getString("content");
    }

    private static String joinText(JSONArray parts) throws Exception {
        StringBuilder s = new StringBuilder();
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject p = parts.getJSONObject(i);
            if (!p.optBoolean("thought")) s.append(p.optString("text"));
        }
        if (s.length() == 0) throw new IOException("AI ने खाली जवाब दिया");
        return s.toString();
    }

    List<String> models() throws Exception {
        if (type == POLLINATIONS) return java.util.Arrays.asList("openai-fast");
        try {
            return fetchModels();
        } catch (Exception e) {
            if (type != PUTER || key.isEmpty()) throw e;
            // examples from Puter's documentation, if the list cannot be fetched
            return java.util.Arrays.asList("claude-sonnet-5-5", "gemini-3.5-flash-lite", "gpt-5.4-nano", "grok-4.7");
        }
    }

    private List<String> fetchModels() throws Exception {
        JSONObject res = call("GET", type == GEMINI ? "/models?pageSize=1000"
                : type == ANTHROPIC ? "/models?limit=1000" : "/models", null);
        JSONArray a = res.getJSONArray(type == GEMINI ? "models" : "data");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject m = a.getJSONObject(i);
            if (type == GEMINI) {
                JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                if (methods != null && !methods.toString().contains("generateContent")) continue;
                String n = m.getString("name");
                out.add(n.startsWith("models/") ? n.substring(7) : n);
            } else {
                out.add(m.getString("id"));
            }
        }
        Collections.sort(out);
        return out;
    }
}
