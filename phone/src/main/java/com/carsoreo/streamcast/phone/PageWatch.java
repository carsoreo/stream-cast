package com.carsoreo.streamcast.phone;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ServiceWorkerClient;
import android.webkit.ServiceWorkerController;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.carsoreo.streamcast.link.Found;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Looks at every request of a WebView and keeps the streams among them. Changes nothing in the page. */
class PageWatch extends WebViewClient {

    /** Service workers belong to no WebView: what they ask for counts for the page that loads out of sight, else for the one in the browser. */
    static volatile PageWatch hidden, visible;

    final Found found;
    private final String userAgent;
    private final Set<JavaScriptReplyProxy> frames = new HashSet<>();

    @SuppressLint("SetJavaScriptEnabled")
    PageWatch(WebView web) {
        found = new Found(web.getContext().getPackageName());
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        // Without this, window.open would replace the page. With it, every new window has to ask, see onCreateWindow.
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        userAgent = settings.getUserAgentString();
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);          // players often sit in a frame of another site
        web.setBackgroundColor(web.getContext().getColor(R.color.page));
        web.setWebViewClient(this);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addWebMessageListener(web, "streamcast", Set.of("*"), this::message);
            WebViewCompat.addDocumentStartJavaScript(web, asset(web.getContext(), "watch.js"), Set.of("*"));
        }
    }

    /** Once for the app. */
    static void watchServiceWorkers() {
        ServiceWorkerController.getInstance().setServiceWorkerClient(new ServiceWorkerClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) {
                PageWatch page = hidden != null ? hidden : visible;
                return page == null ? null : page.look(request);
            }
        });
    }

    /** Called in any thread. */
    void onFound(Found.Item item) {
    }

    /** Called in a thread of the browser. An answer other than null takes the place of the real one. */
    WebResourceResponse answer(String url, Found.Item item) {
        return null;
    }

    void pauseMedia() {
        tellFrames("pause");
    }

    private void tellFrames(String what) {
        for (JavaScriptReplyProxy frame : frames) {
            try {
                frame.postMessage(what);
            } catch (RuntimeException e) {
                // The frame is gone.
            }
        }
    }

    @Override
    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        if (request.isForMainFrame()) {
            found.newPage();
            onFound(null);
        }
        return look(request);
    }

    private WebResourceResponse look(WebResourceRequest request) {
        if (!"GET".equals(request.getMethod())) return null;
        String url = request.getUrl().toString();
        Map<String, String> headers = new HashMap<>(request.getRequestHeaders());
        if (!headers.containsKey("User-Agent")) headers.put("User-Agent", userAgent);
        Found.Item item = found.request(url, headers, CookieManager.getInstance().getCookie(url), System.currentTimeMillis());
        if (item != null) onFound(item);
        return answer(url, item);
    }

    private void message(WebView view, WebMessageCompat message, Uri origin, boolean mainFrame, JavaScriptReplyProxy frame) {
        frames.add(frame);
        if (message.getType() != WebMessageCompat.TYPE_STRING) return;
        try {
            JSONObject said = new JSONObject(String.valueOf(message.getData()));
            if (said.optBoolean("touched")) tellFrames("free");
            Found.Item item = found.answer(said.optString("asked"), said.optString("type"), said.optString("head"));
            if (item != null) onFound(item);
        } catch (JSONException e) {
            // A page may write anything here.
        }
    }

    @Override
    public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
        frames.clear();
    }

    /** Only web addresses: a page cannot start other apps. */
    @Override
    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        String scheme = request.getUrl().getScheme();
        return !"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme);
    }

    @Override
    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        gone();
        return true;
    }

    /** The page crashed, and its WebView cannot be used any more. */
    void gone() {
    }

    private static String asset(Context context, String name) {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8_192];
            for (int n; (n = in.read(buffer)) >= 0; ) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
