package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.carsoreo.streamcast.link.Media;

import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.Set;

/** A browser that nobody sees or hears, for a page that is only to ask for its stream. */
final class HiddenPage {

    private static final String START_VIDEOS = "setInterval(function(){document.querySelectorAll('video').forEach(function(v){v.muted=true;"
            + "if(v.paused){var p=v.play();if(p)p.catch(function(){})}})},1500)";

    private HiddenPage() {
    }

    /** Before the {@link PageWatch}. */
    static WebView create(Context context) {
        WebView web = new WebView(context);
        web.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
        web.layout(0, 0, 1080, 1920);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) WebViewCompat.setAudioMuted(web, true);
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
        return web;
    }

    /** After the {@link PageWatch}, whose script has to be the first. */
    static void startVideos(WebView web) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) WebViewCompat.addDocumentStartJavaScript(web, START_VIDEOS, Set.of("*"));
    }

    /** Picture and sound themselves. */
    static boolean loud(String url) {
        Media.Kind kind = Media.byUrl(url);
        return kind == Media.Kind.SEGMENT || kind == Media.Kind.FILE;
    }

    static WebResourceResponse refusal() {
        return new WebResourceResponse("text/plain", "utf-8", 403, "Not now", Map.of(), new ByteArrayInputStream(new byte[0]));
    }
}
