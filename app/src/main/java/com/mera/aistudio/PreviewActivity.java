package com.mera.aistudio;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.MimeTypeMap;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;

/** Runs the project's web pages. Files are served from a made-up https address, with no file access. */
public class PreviewActivity extends Activity {
    private static final String HOST = "project.local";
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Project project = new Project(getFilesDir());
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (!HOST.equals(request.getUrl().getHost())) return null;
                String path = request.getUrl().getPath();
                path = Project.safePath(path == null ? "" : path.replaceFirst("^/+", ""));
                try {
                    if (path != null && !Project.isSecret(path)) {
                        String ext = path.substring(path.lastIndexOf('.') + 1).toLowerCase();
                        String type = ext.equals("js") || ext.equals("mjs") ? "text/javascript"
                                : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                        return new WebResourceResponse(type == null ? "application/octet-stream" : type,
                                "utf-8", new ByteArrayInputStream(project.read(path)));
                    }
                } catch (Exception ignored) {
                    // falls through to "not found"
                }
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null,
                        new ByteArrayInputStream(new byte[0]));
            }
        });
        setContentView(web);
        web.loadUrl("https://" + HOST + "/" + android.net.Uri.encode(getIntent().getStringExtra("page"), "/"));
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
