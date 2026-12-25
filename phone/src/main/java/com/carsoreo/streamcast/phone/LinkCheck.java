package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.Media;
import com.carsoreo.streamcast.link.PageLinks;
import com.carsoreo.streamcast.link.PrivateAddress;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.StreamProbe;
import com.carsoreo.streamcast.link.Urls;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Opens a link where nobody sees it, waits for the page to ask for a stream, and then tries whether that one plays. In the page, playlists
 * are let through, picture and sound are not.
 */
final class LinkCheck {

    interface Done {
        /** The page is closed again; what it asked for is being tried. */
        void trying();

        /**
         * @param item  null when there is nothing that plays
         * @param again it may only have been bad luck
         * @param links where one can go on from there; null when that is not known, or the link has led away to another site
         */
        void done(Found among, Found.Item item, boolean again, PageLinks links);
    }

    private static final int GIVE_UP_MS = 25_000;
    /** After the page is there. Its player is often the last thing it loads, and some pages only lead on after a few seconds. */
    private static final int QUIET_MS = 7_000;
    /** After the page is there: when it has no player by then, but links, nobody waits for a stream. */
    private static final int PLAYER_MS = 2_500;
    private static final int ENOUGH_LINKS = 3;
    /** A saved page may bring its links bit by bit: it is looked at until there are no more than so long before. */
    private static final int MORE_LINKS_MS = 2_000;
    /** The page's script may hang. */
    private static final int ANSWER_MS = 1_500;
    /** After the first playlist: a list of qualities, or the site's refusal, may follow. */
    private static final int BETTER_MS = 2_500;
    /** Of one page. */
    private static final int STREAMS = 3;

    private static final ExecutorService tries = Executors.newCachedThreadPool(run -> {
        Thread thread = new Thread(run, "stream-probe");
        thread.setDaemon(true);
        return thread;
    });
    /** When a page was last open here. */
    private static long openAt = -60_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Done done;
    private final WebView web;
    private final PageWatch watch;
    private final Set<String> refused = new HashSet<>();
    private final Runnable settle = this::settle;
    private final Runnable end = this::end;
    private final Runnable noPlayer = this::noPlayer;
    private final String url;
    private final String script;
    private final boolean saved;
    private int linksBefore;
    private boolean settling;
    /** The page has loaded. */
    private boolean there;
    /** The page has nothing more to say. */
    private boolean closed;
    private volatile boolean finished;

    /** @param from the page with the link: some sites only let in who comes from there. Null for a saved page, which nobody has linked. */
    LinkCheck(Context context, String url, String from, Done done) {
        this.done = done;
        this.url = url;
        saved = from == null;
        script = PageWatch.asset(context, "links.js");
        boolean atHome = PrivateAddress.isHome(saved ? url : from);
        web = HiddenPage.create(context);
        web.getSettings().setBlockNetworkImage(true);
        watch = new PageWatch(web) {
            @Override
            void onFound(Found.Item item) {
                if (item != null) handler.post(LinkCheck.this::look);
            }

            /** Nobody has tapped this link, so it must not reach the router or the like. */
            @Override
            WebResourceResponse answer(String url, Found.Item item) {
                return HiddenPage.loud(url) || !atHome && PrivateAddress.isHome(url) ? HiddenPage.refusal() : null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !atHome && PrivateAddress.isHome(request.getUrl().toString()) || super.shouldOverrideUrlLoading(view, request);
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                String url = request.getUrl().toString();
                if (!HiddenPage.loud(url)) refused.add(url);
            }

            /** It leads on to another one. */
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                super.onPageStarted(view, url, icon);
                there = false;
                if (closed) return;
                handler.removeCallbacks(end);
                handler.removeCallbacks(noPlayer);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (closed) return;
                there = true;
                handler.removeCallbacks(end);
                handler.postDelayed(end, QUIET_MS);
                handler.removeCallbacks(noPlayer);
                handler.postDelayed(noPlayer, PLAYER_MS);
            }

            /** What comes now takes as long as a new page. */
            @Override
            void pressed() {
                if (closed) return;
                handler.removeCallbacks(noPlayer);
                if (!there) return;
                handler.removeCallbacks(end);
                handler.postDelayed(end, QUIET_MS);
            }

            @Override
            void gone(boolean crashed) {
                if (closed) return;
                close();
                finish(null, null, true, null);
            }
        };
        HiddenPage.startVideos(web, false);
        PageWatch.checks++;
        handler.postDelayed(this::end, GIVE_UP_MS);
        web.loadUrl(url, saved ? Map.of() : Map.of("Referer", from));
    }

    /** One of these pages is open, or was a moment ago: when the browser's process crashes, it may be that one's fault. */
    static boolean maybeToBlame() {
        return PageWatch.checks > 0 || SystemClock.elapsedRealtime() - openAt < 3_000;
    }

    private void look() {
        if (closed || settling || best(false).isEmpty()) return;
        settling = true;
        handler.postDelayed(settle, BETTER_MS);
    }

    private void settle() {
        settling = false;
        List<Found.Item> best = best(false);
        if (!best.isEmpty()) leave(best);          // else it was refused, or the page went on to another
    }

    private void end() {
        leave(best(true));
    }

    private void noPlayer() {
        if (watch.found.all().isEmpty()) links(links -> {
            if (links.player || links.links.size() < ENOUGH_LINKS || !watch.found.all().isEmpty()) return;
            boolean more = saved && links.links.size() > linksBefore;
            linksBefore = links.links.size();
            if (more) handler.postDelayed(noPlayer, MORE_LINKS_MS);
            else leave(List.of(), links);
        });
    }

    /** @param files a single file is often advertising: only when there is nothing else */
    private List<Found.Item> best(boolean files) {
        List<Found.Item> best = new ArrayList<>();
        for (Found.Item item : watch.found.all()) {
            if (best.size() < STREAMS && !refused.contains(item.url) && (files || item.kind != Media.Kind.FILE)) best.add(item);
        }
        return best;
    }

    private void links(Consumer<PageLinks> then) {
        web.evaluateJavascript(script, answer -> {
            // Not web.getUrl(): that names a page the browser was led to, also when it was not let in there.
            if (!closed) then.accept(Ads.links(null, String.valueOf(answer)));
        });
    }

    /** What the page links to is still wanted when its streams turn out to be dead. */
    private void leave(List<Found.Item> streams) {
        handler.postDelayed(() -> leave(streams, null), ANSWER_MS);
        links(links -> leave(streams, links));
    }

    private void leave(List<Found.Item> streams, PageLinks links) {
        if (closed) return;
        Found among = watch.found;
        boolean asked = !among.all().isEmpty();
        PageLinks further = links != null && Urls.sameSite(Urls.host(url), Urls.host(links.page)) ? links : null;
        close();
        if (streams.isEmpty()) {
            Report.say("list: " + Report.place(url) + (asked ? ": streams refused" : ": asked for no stream") + (further == null ? "" : ", " + further.links.size() + " links"));
            finish(null, null, asked, further);
            return;
        }
        done.trying();
        if (links != null) among.title = links.title;
        List<Stream> ready = new ArrayList<>();
        for (Found.Item item : streams) ready.add(among.stream(item, "probe", ""));
        String page = links != null ? links.page : url;
        tries.execute(() -> {
            int plays = -1;
            for (int i = 0; i < ready.size() && plays < 0 && !finished; i++) {
                StreamProbe.Facts facts = StreamProbe.look(ready.get(i), page, () -> finished);
                streams.get(i).facts = facts;
                if (facts.problem == null) plays = i;
                if (!finished) Report.say("list: " + Report.place(page) + " " + ready.get(i).kind + " " + Report.stream(ready.get(i).url) + ": " + (facts.problem == null ? "plays" : facts.problem));
            }
            Found.Item item = plays < 0 ? null : streams.get(plays);
            handler.post(() -> finish(item == null ? null : among.only(item), item, false, further));
        });
    }

    /**
     * Whether a stream that was found some time ago still plays, without its page. When it does not, its link may only have run out.
     *
     * @return what stops it
     */
    static Runnable again(Found among, Found.Item item, String page, Consumer<Boolean> plays) {
        AtomicBoolean stopped = new AtomicBoolean();
        Handler handler = new Handler(Looper.getMainLooper());
        Stream stream = among.stream(item, "probe", "");
        tries.execute(() -> {
            StreamProbe.Facts facts = StreamProbe.look(stream, page, stopped::get);
            handler.post(() -> {
                if (stopped.get()) return;
                if (facts.problem == null) item.facts = facts;
                plays.accept(facts.problem == null);
            });
        });
        return () -> stopped.set(true);
    }

    void cancel() {
        finished = true;
        if (!closed) close();
    }

    private void finish(Found among, Found.Item item, boolean again, PageLinks links) {
        if (finished) return;
        finished = true;
        done.done(among, item, again, links);
    }

    private void close() {
        closed = true;
        handler.removeCallbacksAndMessages(null);
        PageWatch.checks--;
        openAt = SystemClock.elapsedRealtime();
        web.stopLoading();
        // Not from inside one of its own callbacks.
        handler.post(web::destroy);
    }
}
