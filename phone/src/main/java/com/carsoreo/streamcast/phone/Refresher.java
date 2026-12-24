package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.Stream;

import java.util.List;
import java.util.Map;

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

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Stream old;
    private final Done done;
    final WebView web;
    private final PageWatch watch;
    private boolean finished;

    /** @param from the page that led there, or null */
    Refresher(Context context, String page, String from, Stream old, Done done) {
        this.old = old;
        this.done = done;
        web = HiddenPage.create(context);
        watch = new PageWatch(web) {
            @Override
            void onFound(Found.Item item) {
                if (item != null) handler.post(Refresher.this::look);
            }

            @Override
            WebResourceResponse answer(String url, Found.Item item) {
                boolean wanted = item != null && Found.successor(old.url, old.kind, List.of(item)) != null;
                return wanted || HiddenPage.loud(url) ? HiddenPage.refusal() : null;
            }

            @Override
            void gone(boolean crashed) {
                finish(null);
            }
        };
        HiddenPage.startVideos(web, true);
        PageWatch.hidden = watch;
        handler.postDelayed(this::lastChance, GIVE_UP_MS);
        web.loadUrl(page, from == null ? Map.of() : Map.of("Referer", from));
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
