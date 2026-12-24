package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.os.Looper;
import android.webkit.WebResourceResponse;

import com.carsoreo.streamcast.link.AdHosts;
import com.carsoreo.streamcast.link.PageLinks;
import com.carsoreo.streamcast.link.Urls;

import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** What is not loaded: known advertising, unless somebody has allowed it for the site. */
final class Ads {

    /** The short list first; the long one takes a moment to read. */
    private static volatile AdHosts hosts;
    private static FutureTask<Void> reading;
    private static volatile Set<String> allowed = Set.of();

    private Ads() {
    }

    /** Once for the app, before the first page. */
    static synchronized void load(Context context) {
        if (hosts == null) {
            Context app = context.getApplicationContext();
            String own = PageWatch.asset(app, "ads.txt");
            hosts = new AdHosts(own);
            reading = new FutureTask<>(() -> {
                hosts = new AdHosts(own, PageWatch.asset(app, "popupads.txt"));
                return null;
            });
            new Thread(reading, "ad-list").start();
        }
        allowed = Set.copyOf(new Store(context).adsAllowed());
    }

    /** @param page the page that asks for it, null when not known */
    static boolean is(String url, String page) {
        if (hosts == null) return false;
        // The browser's own threads can wait, so that the first page is not the one with the advertising.
        if (!reading.isDone() && Looper.myLooper() != Looper.getMainLooper()) finishReading();
        if (!hosts.has(Urls.host(url))) return false;
        return page == null || !Urls.sameSite(Urls.host(url), Urls.host(page)) && !allowedOn(page);
    }

    static void finishReading() {
        try {
            reading.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            // Then the short list has to do.
        }
    }

    static boolean allowedOn(String page) {
        for (String site : allowed) if (Urls.sameSite(site, Urls.host(page))) return true;
        return false;
    }

    /** An empty answer instead of none: a page that gets an error often stops. */
    static WebResourceResponse nothing() {
        return new WebResourceResponse("text/plain", "utf-8", 200, "OK", Map.of("Access-Control-Allow-Origin", "*"), new ByteArrayInputStream(new byte[0]));
    }

    /** See {@link PageLinks#of}. */
    static PageLinks links(String page, String script) {
        return PageLinks.of(page, script, url -> is(url, page));
    }
}
