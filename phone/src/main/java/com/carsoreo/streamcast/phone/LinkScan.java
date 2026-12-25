package com.carsoreo.streamcast.phone;

import android.content.Context;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.PageLinks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The links of one page, and the streams behind them: on the page a link leads to, or up to two pages further on.
 *
 * Every page of a site links to the same menus and lists, so only links that are new on a page count as its own. That, an end at the first
 * stream, and a limit on all pages together keep three layers from becoming thousands of pages.
 */
final class LinkScan {

    enum State { WAITING, CHECKING, FOUND, NOTHING }

    static final class Row {
        final String url;
        String name;
        final Row above;
        final int layer;
        /** What the page's link stands under, see {@link PageLinks.Link#heading}. */
        final String heading;
        /** See {@link PageLinks.Link#over}. */
        final String over;
        /** See {@link PageLinks.Link#starts}. */
        final long starts;
        private final int number;
        final List<Row> below = new ArrayList<>();
        /** Of this page alone, without those below. */
        State state = State.WAITING;
        /** What its page had asked for, and the best of it; null unless FOUND. */
        Found among;
        Found.Item item;
        /** The stream that was found first, here or below. */
        Row first;
        private boolean again;
        private int opened;

        private Row(PageLinks.Link link, Row above, int number) {
            url = link.url;
            name = link.name;
            heading = link.heading;
            over = link.over;
            starts = link.starts;
            this.above = above;
            this.number = number;
            layer = above == null ? 1 : above.layer + 1;
        }

        Row top() {
            return above == null ? this : above.top();
        }

        /** The way from the page's link to here, when that is not the link itself. */
        String way() {
            String way = "";
            for (Row row = this; row.above != null; row = row.above) way = way.isEmpty() ? row.name : row.name + " · " + way;
            return way;
        }

        /** The words of all links on the way, from the page on. */
        List<String> names() {
            List<String> names = above == null ? new ArrayList<>() : above.names();
            names.add(name);
            return names;
        }
    }

    interface Listener {
        void changed();

        /** The one that was tapped is ready. @param stream null when there is none behind it */
        void ready(Row top, Row stream);
    }

    /** How a link is looked at; a stand-in in tests. */
    interface Checker {
        /** @return what stops it */
        Runnable check(String url, String from, LinkCheck.Done done);
    }

    private static final int LAYERS = 3;
    private static final int AT_ONCE = 4;
    /** Of the page's own links; the rest is only looked at when tapped. */
    private static final int BY_ITSELF = 60;
    /** Behind one link. */
    private static final int BEHIND_ONE = 12;
    private static final int ALL_PAGES = 150;
    /** So many have to be read before one can tell what is on all of them. */
    private static final int ENOUGH_PAGES = 3;
    /** What a tap may open on top of that. */
    private static final int FOR_A_TAP = 40;

    final String page;
    final List<Row> rows = new ArrayList<>();
    private final Checker checker;
    private final Set<String> worked;
    private final Listener listener;
    private final Map<Row, Runnable> running = new HashMap<>();
    /** Those whose page is closed again. */
    private final Set<Row> trying = new HashSet<>();
    /** With a stream that plays, in the order they were found: so nothing moves under a finger. */
    final List<Row> found = new ArrayList<>();
    /** Everything the page itself links to, also what is not worth a look. */
    private final Set<String> onPage = new HashSet<>();
    private final Set<String> taken = new HashSet<>();
    /** By layer: how many pages were read, and on how many of them a link was. */
    private final int[] read = new int[LAYERS + 1];
    private final Map<String, Integer> seen = new HashMap<>();
    private Row wanted;
    private int opened;
    private final int atOnce;
    private int most;
    private boolean paused;

    /** @param worked the addresses on the way to streams that played the last time: these are looked at first */
    LinkScan(Context context, String page, Collection<String> worked, Listener listener) {
        this(page, worked, (url, from, done) -> new LinkCheck(context, url, from, done)::cancel, listener, AT_ONCE, ALL_PAGES);
    }

    LinkScan(String page, Collection<String> worked, Checker checker, Listener listener, int atOnce, int most) {
        this.atOnce = atOnce;
        this.most = most;
        this.page = page;
        this.worked = Set.copyOf(worked);
        this.checker = checker;
        this.listener = listener;
        onPage.add(page);
    }

    /** Pages often bring their links bit by bit: those that are new go to the end. */
    void add(PageLinks links) {
        onPage.addAll(links.all);
        for (PageLinks.Link link : links.links) {
            Row there = null;
            for (Row row : rows) if (row.url.equals(link.url)) there = row;
            if (there == null) rows.add(new Row(link, null, rows.size()));
            else there.name = link.name;
        }
        next();
        listener.changed();
    }

    /** Somebody tapped a link of the page: before all others. The last tap counts. */
    void want(Row top) {
        wanted = top;
        if (top.first == null) most = Math.max(most, opened + FOR_A_TAP);
        next();
        if (!answer()) listener.changed();
    }

    /** @return whether the tapped one is ready now */
    private boolean answer() {
        Row top = wanted;
        if (top == null || top.first == null && busy(top)) return false;
        wanted = null;
        listener.changed();
        // What a page further on plays may be the site's own channel, linked from everywhere. That only shows after some pages.
        if (top.first == null || top.first == top || read[1] >= ENOUGH_PAGES) listener.ready(top, top.first);
        return true;
    }

    /** Something else was chosen. */
    void unwant() {
        wanted = null;
    }

    boolean isWanted(Row top) {
        return top == wanted;
    }

    /** The links nobody knows about yet. */
    List<Row> open() {
        return tops(true);
    }

    /** The links without a stream that plays. */
    List<Row> without() {
        return tops(false);
    }

    private List<Row> tops(boolean open) {
        List<Row> some = new ArrayList<>();
        for (Row top : rows) if (top.first == null && (busy(top) || left(top)) == open) some.add(top);
        return some;
    }

    /** Pages that were looked at. */
    int checked() {
        int n = 0;
        for (Row row : rows) n += count(row, State.FOUND) + count(row, State.NOTHING);
        return n;
    }

    private static int count(Row row, State state) {
        int n = row.state == state ? 1 : 0;
        for (Row one : row.below) n += count(one, state);
        return n;
    }

    boolean busy() {
        return !running.isEmpty();
    }

    /** It, or something behind it, is being looked at or will be. */
    boolean busy(Row row) {
        if (row.state == State.CHECKING || row.state == State.WAITING && mayOpen(row)) return true;
        for (Row one : row.below) if (busy(one)) return true;
        return false;
    }

    /** It is a link of the page that nobody has looked at, nor will unless it is tapped. */
    boolean left(Row top) {
        return top.state == State.WAITING;
    }

    void pause() {
        paused = true;
        wanted = null;
        for (Map.Entry<Row, Runnable> one : running.entrySet()) {
            one.getValue().run();
            Row row = one.getKey();
            row.state = State.WAITING;
            opened--;
            if (row.above != null) row.above.opened--;
        }
        running.clear();
        trying.clear();
    }

    void resume() {
        if (!paused) return;
        paused = false;
        next();
        listener.changed();
    }

    private boolean mayOpen(Row row) {
        if (opened >= most) return false;
        if (worked.contains(row.url)) return true;
        return row.above == null ? row.number < BY_ITSELF || row == wanted : row.above.opened < BEHIND_ONE && !everywhere(row);
    }

    /** On most pages of its layer: that belongs to the site, not to the page above it. */
    private boolean everywhere(Row row) {
        int pages = read[row.above.layer];
        return pages >= ENOUGH_PAGES && seen.getOrDefault(row.above.layer + " " + row.url, 0) * 2 > pages;
    }

    /** Whether a stream further on belongs to the link of the page, and not to the site: that shows after some pages, or when all are read. */
    boolean own(Row row) {
        if (row.above == null) return true;
        int pages = read[row.above.layer];
        return pages < 2 || seen.getOrDefault(row.above.layer + " " + row.url, 0) * 2 <= pages;
    }

    /** Enough pages are read to say so, see {@link #own}. */
    boolean sure() {
        return read[1] >= ENOUGH_PAGES;
    }

    /** One of the pages has a link to there, or there were more pages than could be read. */
    boolean mayLeadTo(String url) {
        return onPage.contains(url) || taken.contains(url) || opened >= most;
    }

    private void next() {
        while (!paused) {
            Row row = wanted == null || wanted.first != null ? null : waiting(wanted, LAYERS);
            // For a tap there is always one place more.
            int loading = running.size() - trying.size();
            if (row == null && loading < atOnce) row = nextOfAll();
            if (row == null || loading > atOnce) return;
            start(row);
        }
    }

    /** Layer by layer. What is on every page only shows when a layer is done. */
    private Row nextOfAll() {
        for (Row top : rows) {
            Row row = workedBefore(top);
            if (row != null) return row;
        }
        for (int layer = 1; layer <= LAYERS; layer++) {
            for (Row top : rows) {
                Row row = waiting(top, layer);
                if (row != null) return row;
            }
            for (Row row : running.keySet()) if (row.layer <= layer) return null;
        }
        return null;
    }

    private Row workedBefore(Row row) {
        if (!worked.contains(row.url) || row.first != null) return null;
        if (row.state == State.WAITING) return mayOpen(row) ? row : null;
        for (Row one : row.below) {
            Row waits = workedBefore(one);
            if (waits != null) return waits;
        }
        return null;
    }

    /** Links that say when something begins there, and lead to nothing that plays now. */
    List<Row> soon(long now) {
        List<Row> soon = new ArrayList<>();
        for (Row top : rows) if (top.first == null) soon(top, now, soon);
        return soon;
    }

    private void soon(Row row, long now, List<Row> soon) {
        if (row.starts > now && own(row)) soon.add(row);
        for (Row one : row.below) soon(one, now, soon);
    }

    /** What to look at first the next time. */
    Set<String> ways() {
        Set<String> ways = new LinkedHashSet<>();
        for (Row row : found) {
            // The site's own channel, linked from everywhere, is not worth it; that only shows after some pages.
            if (row.above != null && (read[1] < ENOUGH_PAGES || everywhere(row))) continue;
            for (Row on = row; on != null; on = on.above) ways.add(on.url);
        }
        return ways;
    }

    private Row waiting(Row row, int deepest) {
        if (row.layer > deepest) return null;
        if (row.state == State.WAITING && mayOpen(row)) return row;
        for (Row one : row.below) {
            Row waits = waiting(one, deepest);
            if (waits != null) return waits;
        }
        return null;
    }

    private void start(Row row) {
        row.state = State.CHECKING;
        opened++;
        if (row.above != null) row.above.opened++;
        running.put(row, checker.check(row.url, from(row), new LinkCheck.Done() {
            @Override
            public void trying() {
                trying.add(row);
                next();
                listener.changed();
            }

            @Override
            public void done(Found among, Found.Item item, boolean again, PageLinks links) {
                running.remove(row);
                trying.remove(row);
                over(row, among, item, again, links);
                next();
                if (!answer()) listener.changed();
            }
        }));
    }

    /** The page that has the link. */
    String from(Row row) {
        return row.above == null ? page : row.above.url;
    }

    private void over(Row row, Found among, Found.Item item, boolean again, PageLinks links) {
        // Several new visitors at once can get in each other's way: the last cookie counts.
        if (again && !row.again) {
            row.again = true;
            row.state = State.WAITING;
            opened--;
            if (row.above != null) row.above.opened--;
        } else if (item != null) {
            row.state = State.FOUND;
            row.among = among;
            row.item = item;
            found.add(row);
            if (row.top().first == null) row.top().first = row;
        } else {
            row.state = State.NOTHING;
            if (links != null && row.layer < LAYERS) goOn(row, links);
        }
    }

    private void goOn(Row row, PageLinks links) {
        read[row.layer]++;
        for (PageLinks.Link link : links.links) {
            if (onPage.contains(link.url)) continue;
            seen.merge(row.layer + " " + link.url, 1, Integer::sum);
            if (taken.add(link.url)) row.below.add(new Row(link, row, row.below.size()));
        }
    }
}
