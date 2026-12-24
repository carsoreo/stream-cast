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
    /** Pages that {@link LinkCheck} has open. With several at once nobody knows which one a service worker asks for, so then it counts for none. */
    static volatile int checks;

    /** What the page on the screen has asked for. */
    volatile Found found;
    /** For the page that is on its way; it may never come, a download for example. */
    private volatile Found next;
    private volatile boolean reload;
    private volatile String current;
    /** The page that is there or on its way. */
    private volatile String top;
    private final String app;
    private final String userAgent;
    private final Set<JavaScriptReplyProxy> frames = new HashSet<>();

    @SuppressLint("SetJavaScriptEnabled")
    PageWatch(WebView web) {
        app = web.getContext().getPackageName();
        found = new Found(app);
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
                PageWatch page = hidden != null ? hidden : checks > 0 ? null : visible;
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
        if (!request.isForMainFrame()) {
            if (Ads.is(request.getUrl().toString(), top)) return Ads.nothing();
        } else {
            top = request.getUrl().toString();
            reload = request.getUrl().toString().equals(current);
            next = new Found(app);
        }
        return look(request);
    }

    private WebResourceResponse look(WebResourceRequest request) {
        if (!"GET".equals(request.getMethod())) return null;
        String url = request.getUrl().toString();
        Map<String, String> headers = new HashMap<>(request.getRequestHeaders());
        if (!headers.containsKey("User-Agent")) headers.put("User-Agent", userAgent);
        String cookie = CookieManager.getInstance().getCookie(url);
        long now = System.currentTimeMillis();
        Found coming = next;
        // Until the new page is there nobody knows which of the two asks. What the old one had already is the old one's.
        boolean both = coming != null && (reload || !found.has(url));
        Found.Item item = found.request(url, headers, cookie, now);
        if (both) coming.request(url, headers, cookie, now);
        if (item != null) onFound(item);
        return answer(url, item);
    }

    private void message(WebView view, WebMessageCompat message, Uri origin, boolean mainFrame, JavaScriptReplyProxy frame) {
        frames.add(frame);
        if (message.getType() != WebMessageCompat.TYPE_STRING) return;
        try {
            JSONObject said = new JSONObject(String.valueOf(message.getData()));
            if (said.optBoolean("touched")) tellFrames("free");
            Found coming = next;
            if (coming != null) coming.answer(said.optString("asked"), said.optString("type"), said.optString("head"));
            Found.Item item = found.answer(said.optString("asked"), said.optString("type"), said.optString("head"));
            if (item != null) onFound(item);
        } catch (JSONException e) {
            // A page may write anything here.
        }
    }

    @Override
    public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
        frames.clear();
        current = top = url;          // after a redirect, nobody has asked about this one
        Found coming = next;
        next = null;
        found = coming != null ? coming : new Found(app);
        onFound(null);
    }

    /** Only web addresses: a page cannot start other apps. And none that lead away to advertising. */
    @Override
    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        String scheme = request.getUrl().getScheme();
        return !"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme) || Ads.is(request.getUrl().toString(), top);
    }

    @Override
    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        gone(detail.didCrash());
        return true;
    }

    /** Its WebView cannot be used any more. @param crashed false when Android needed the memory */
    void gone(boolean crashed) {
    }

    static String asset(Context context, String name) {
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
