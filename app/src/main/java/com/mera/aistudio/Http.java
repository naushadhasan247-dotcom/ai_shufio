package com.mera.aistudio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

final class Http {
    static final class Result {
        final int code;
        final String body;
        final String location;      // redirect target, if any
        Result(int code, String body, String location) {
            this.code = code;
            this.body = body;
            this.location = location;
        }
    }

    /** headers: name, value, name, value ... */
    static Result send(String method, String url, String body, String... headers) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod(method);   // Android supports PATCH
            c.setConnectTimeout(30000);
            c.setReadTimeout(600000);
            // never forward keys to a redirected host
            c.setInstanceFollowRedirects(false);
            for (int i = 0; i + 1 < headers.length; i += 2) c.setRequestProperty(headers[i], headers[i + 1]);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            int code = c.getResponseCode();
            InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                in.close();
            }
            return new Result(code, new String(out.toByteArray(), StandardCharsets.UTF_8),
                    c.getHeaderField("Location"));
        } finally {
            c.disconnect();
        }
    }
}
