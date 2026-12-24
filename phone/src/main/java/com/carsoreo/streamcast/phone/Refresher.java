package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.Media;
import com.carsoreo.streamcast.link.Stream;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Loads the page again where nobody sees it, until it asks for its stream. That request is not let through, so the link is
 * still unused when the TV gets it, and nothing can be heard on the phone.
 */
final class Refresher {

    interface Done {
        /** @param stream null when the page asked for nothing that fits */
        void done(Stream stream);
    }

    private static final int GIVE_UP_MS = 40_000;
    /** The same host but another file name: something better may follow. */
    private static final int BETTER_MS = 4_000;
    /** The same file name in another folder: a new token, or another channel of the page. */
    private static final int OTHERS_MS = 2_000;

    private static final String START_VIDEOS = "setInterval(function(){document.querySelectorAll('video').forEach(function(v){v.muted=true;"
            + "if(v.paused){var p=v.play();if(p)p.catch(function(){})}})},1500)";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Stream old;
    private final Done done;
    final WebView web;
    private final PageWatch watch;
    private boolean finished;

    Refresher(Context context, String page, Stream old, Done done) {
        this.old = old;
        this.done = done;
        web = new WebView(context);
        web.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
        web.layout(0, 0, 1080, 1920);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        watch = new PageWatch(web) {
            @Override
            void onFound(Found.Item item) {
                if (item != null) handler.post(Refresher.this::look);
            }

            @Override
            WebResourceResponse answer(String url, Found.Item item) {
                Media.Kind kind = Media.byUrl(url);
                boolean wanted = item != null && Found.successor(old.url, old.kind, List.of(item)) != null;
                boolean loud = kind == Media.Kind.SEGMENT || kind == Media.Kind.FILE;
                return wanted || loud ? new WebResourceResponse("text/plain", "utf-8", 403, "Not now", Map.of(), new ByteArrayInputStream(new byte[0])) : null;
            }

            @Override
            void gone(boolean crashed) {
                finish(null);
            }
        };
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) WebViewCompat.addDocumentStartJavaScript(web, START_VIDEOS, Set.of("*"));
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                return true;          // else it goes to the system log
            }

            // There is no window to show a dialog in.
            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                result.cancel();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                result.cancel();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String value, JsPromptResult result) {
                result.cancel();
                return true;
            }

            @Override
            public boolean onJsBeforeUnload(WebView view, String url, String message, JsResult result) {
                result.confirm();
                return true;
            }
        });
        PageWatch.hidden = watch;
        handler.postDelayed(this::lastChance, GIVE_UP_MS);
        web.loadUrl(page);
    }

    private void look() {
        if (finished) return;
        Found.Item item = Found.successor(old.url, old.kind, watch.found.all());
        if (item == null) return;
        int sameness = Found.sameness(old.url, item.url);
        if (sameness == 2) take(item);
        else handler.postDelayed(() -> {
            Found.Item best = Found.successor(old.url, old.kind, watch.found.all());
            if (!finished && best != null) take(best);          // null when the page has loaded itself again meanwhile
        }, sameness == 1 ? OTHERS_MS : BETTER_MS);
    }

    /** Some sites change the host and the file name every time. */
    private void lastChance() {
        for (Found.Item item : watch.found.all()) {
            if (item.kind == old.kind) {
                take(item);
                return;
            }
        }
        finish(null);
    }

    private void take(Found.Item item) {
        finish(watch.found.stream(item, old.id, old.title));
    }

    void cancel() {
        if (finished) return;
        finished = true;
        close();
    }

    private void finish(Stream stream) {
        if (finished) return;
        finished = true;
        close();
        done.done(stream);
    }

    private void close() {
        handler.removeCallbacksAndMessages(null);
        if (PageWatch.hidden == watch) PageWatch.hidden = null;
        web.stopLoading();
        // Not from inside one of its own callbacks.
        handler.post(web::destroy);
    }
}
