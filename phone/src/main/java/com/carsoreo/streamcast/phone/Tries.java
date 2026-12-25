package com.carsoreo.streamcast.phone;

import android.os.Handler;
import android.os.Looper;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.OnNow;
import com.carsoreo.streamcast.link.PageLinks;
import com.carsoreo.streamcast.link.Recovery;
import com.carsoreo.streamcast.link.Stream;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** One thing that several pages play. When the TV cannot play what one page has, the next page's turn comes by itself, also with the screen off. */
final class Tries {

    /** A stream that was seen to play a short time ago. */
    static final class Known {
        final Stream stream;
        /** When its page asked for the link. */
        final long at;

        Known(Stream stream, long at) {
            this.stream = stream;
            this.at = at;
        }
    }

    interface Memory {
        /** Null when its page has to be opened first. */
        Known stream(OnNow.Way way, String id, String title);

        /** What became of it on the TV. */
        void tried(OnNow.Way way, boolean worked);

        /** Its page has no stream any more. */
        void gone(OnNow.Way way);
    }

    interface Tv {
        void play(Stream stream, long linkAt, OnNow.Way way);

        /** Another page is being looked at, or that is over. */
        void changed();

        /** No page has a stream. */
        void nothing();
    }

    /** The TV itself tries for a minute and a half and more. With another page at hand nobody waits that long. */
    private static final int STUCK_MS = 40_000;

    private final String title;
    private final List<OnNow.Way> ways;
    private final LinkScan.Checker checker;
    private final Memory memory;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Tv tv;
    private OnNow.Way now;
    /** The one that had not begun in time: it may still do so while another page is being looked at. Else null. */
    private OnNow.Way late;
    private Runnable looking;
    /** Something was on the TV: then its error says enough. */
    private boolean played, steady, over;
    private String state = "";
    private final Runnable stuck = this::stuck;

    /** @param ways the best first */
    Tries(String title, List<OnNow.Way> ways, LinkScan.Checker checker, Memory memory) {
        this.title = title;
        this.ways = new ArrayList<>(ways);
        this.checker = checker;
        this.memory = memory;
    }

    String title() {
        return title;
    }

    void begin(Tv tv) {
        this.tv = tv;
        next();
    }

    private void next() {
        if (over) return;
        if (ways.isEmpty() && late != null) {
            stay();
            tv.changed();
            return;
        }
        if (ways.isEmpty()) {
            now = null;
            if (!played) tv.nothing();
            tv.changed();
            return;
        }
        now = ways.remove(0);
        steady = false;
        state = "";
        String id = UUID.randomUUID().toString();
        Known known = memory.stream(now, id, title);
        if (known != null) {
            play(known.stream, known.at);
            return;
        }
        look(id, true);
        tv.changed();
    }

    private void look(String id, boolean first) {
        OnNow.Way way = now;
        looking = checker.check(way.url, way.from, new LinkCheck.Done() {
            @Override
            public void trying() {
            }

            @Override
            public void done(Found among, Found.Item item, boolean again, PageLinks links) {
                if (over) return;
                looking = null;
                if (item != null) {
                    play(among.stream(item, id, title), item.at);
                } else if (again && first) {
                    look(id, false);
                } else {
                    memory.gone(way);
                    next();
                }
            }
        });
    }

    private void play(Stream stream, long at) {
        played = true;
        late = null;
        tv.play(stream, at, now);
    }

    private void steady(OnNow.Way way) {
        if (over || way != now || looking != null) return;
        if (steady || !Set.of("playing", "paused").contains(state)) return;
        steady = true;
        memory.tried(way, true);
    }

    /** Back to the one that is still on the TV. */
    private void stay() {
        if (looking != null) {
            looking.run();
            ways.add(0, now);
        }
        looking = null;
        now = late;
        late = null;
        state = "";
    }

    /**
     * What the TV says about the stream of this page.
     *
     * @param state    "away" when its app was left there: then nobody waits for another page, which would bring it back
     * @param renewing it gets another link for it
     */
    void said(String page, String state, boolean renewing) {
        if (over || now == null) return;
        if (late != null && late.url.equals(page) && Set.of("playing", "paused", "away").contains(state)) stay();
        if (looking != null || !now.url.equals(page) || renewing) return;
        if (state.equals(this.state)) return;
        this.state = state;
        handler.removeCallbacks(stuck);
        if (state.equals("error")) {
            failed();
        } else if (state.equals("loading")) {
            handler.postDelayed(stuck, STUCK_MS);
        } else if (state.equals("playing") && !steady) {
            OnNow.Way way = now;
            handler.postDelayed(() -> steady(way), Recovery.STEADY_MS);
        }
    }

    private void stuck() {
        if (!over && now != null && looking == null && state.equals("loading") && !ways.isEmpty()) {
            late = now;
            failed();
        }
    }

    private void failed() {
        memory.tried(now, false);
        next();
    }

    /** While a page is being opened for it: that one and those whose turn may come. Else none. */
    Set<String> looking() {
        Set<String> urls = new LinkedHashSet<>();
        if (looking == null) return urls;
        urls.add(now.url);
        for (OnNow.Way way : ways) urls.add(way.url);
        return urls;
    }

    void cancel() {
        over = true;
        handler.removeCallbacksAndMessages(null);
        if (looking != null) looking.run();
        looking = null;
    }
}
