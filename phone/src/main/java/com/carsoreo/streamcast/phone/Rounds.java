package com.carsoreo.streamcast.phone;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.OnNow;
import com.carsoreo.streamcast.link.PageLinks;
import com.carsoreo.streamcast.link.Saved;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.StreamProbe;
import com.carsoreo.streamcast.link.Title;
import com.carsoreo.streamcast.link.Urls;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Goes round the saved pages and the links on them for what plays, again and again while somebody looks at the list.
 *
 * All pages share a few places, and one site gets fewer. First comes what is known to have played, then the saved pages in turn with their
 * links, so that none has to wait for the many links of another. A page that was looked at a short time ago is not opened again, and there
 * is a limit on pages and data for every ten minutes.
 */
final class Rounds {

    /** Looks at pages; a stand-in in tests. */
    interface Eyes extends LinkScan.Checker {
        /** Whether a stream still plays, without opening its page. @return what stops it */
        Runnable again(Found among, Found.Item item, String page, Consumer<Boolean> plays);
    }

    /** What the phone has to say; a stand-in in tests. */
    interface Phone {
        long now();

        /** Bytes received since any time. */
        long received();

        /** False without a network, on mobile data that nobody has allowed, and the like. */
        boolean mayLoad();

        /** The data is somebody's mobile data. */
        boolean sparing();

        /** There is little memory left. */
        boolean tight();
    }

    interface Listener {
        void changed();
    }

    private static final int AT_ONCE = 3;
    private static final int ONE_SITE = 2;
    /** With those whose stream is asked without its page. */
    private static final int ASKED_AT_ONCE = 6;
    private static final int SITE_PAUSE_MS = 500;
    /** Of one saved page with all its links, in one round. */
    private static final int EACH = 150;
    private static final int SPELL_MS = 10 * 60_000;
    static final int PAGES_A_SPELL = 480;
    static final long BYTES_A_SPELL = 200L << 20, BYTES_OF_MOBILE_DATA = 40L << 20;
    /** So long nobody asks again whether something plays. */
    static final int PLAYS_MS = 5 * 60_000;
    /** The same for the other pages with the same thing, as long as the first plays. */
    static final int OTHERS_MS = 15 * 60_000;
    /** Or whether a saved page has other links. */
    static final int PAGE_MS = 10 * 60_000;
    /** Or whether something has begun where nothing was. */
    static final int NOTHING_MS = 20 * 60_000;
    private static final int TICK_MS = 15_000;
    private static final int KEEP = 600;
    private static final long NEVER = Long.MIN_VALUE / 2;

    /** The lower, the sooner. */
    private enum Rank { PLAYED, PAGE, LINK }

    /** What a page has shown. */
    private static final class Known {
        Found among;
        /** Null when nothing plays there. */
        Found.Item item;
        PageLinks links;
        long at;
    }

    private final class Job {
        final Rank rank;
        final String url, from;
        final LinkCheck.Done done;
        /** What was seen a short time ago does not count. */
        final boolean anew;
        /** Its page has to be opened: for its links, or because the stream alone no longer answers. */
        boolean whole;
        /** No page is open for it. */
        boolean light;
        Runnable stop = () -> { };

        Job(Rank rank, String url, String from, boolean anew, LinkCheck.Done done) {
            this.rank = rank;
            this.url = url;
            this.from = from;
            this.anew = anew;
            this.done = done;
            whole = rank == Rank.PAGE;
        }

        void cancel() {
            waiting.remove(this);
            if (going.remove(this)) stop.run();
        }
    }

    private static final class Source {
        final String page;
        LinkScan scan;
        Job job;
        boolean busy, second;
        /** When it was looked at to the end. */
        long at = NEVER;
        /** So many streams of the scan are in the list. */
        int listed;

        Source(String page) {
            this.page = page;
        }
    }

    private final Store store;
    private final OnNow onNow;
    private final Eyes eyes;
    private final Phone phone;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Source> sources = new ArrayList<>();
    private final List<Job> waiting = new ArrayList<>(), going = new ArrayList<>();
    private final Set<String> asked = new HashSet<>();
    private final Map<String, Long> sites = new HashMap<>();
    private final Map<String, Known> known = lastOnes();
    /** When something begins behind a link, as the pages say. */
    private final Map<String, Long> begins = lastOnes();
    private final Runnable tick = this::tick;
    private final Runnable next = this::next;
    private boolean running;
    private Rank last = Rank.LINK;
    private long spell = NEVER, bytesBefore;
    private int opened;
    /** For the report: since when it goes round, and with how much received. */
    private long roundAt = NEVER, roundBytes;
    private int roundOpened;

    Rounds(Store store, OnNow onNow, Eyes eyes, Phone phone, Listener listener) {
        this.store = store;
        this.onNow = onNow;
        this.eyes = eyes;
        this.phone = phone;
        this.listener = listener;
    }

    private static <T> Map<String, T> lastOnes() {
        return new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, T> eldest) {
                return size() > KEEP;
            }
        };
    }

    // From outside

    /** Somebody looks at the list, or no longer does. */
    void run(boolean now) {
        if (running == now) return;
        running = now;
        handler.removeCallbacksAndMessages(null);
        if (now) tick();
        else rest();
    }

    /** From the beginning: what was seen a short time ago does not count. */
    void anew() {
        boolean was = running;
        run(false);
        known.values().removeIf(one -> one.item == null);
        for (Source source : sources) {
            source.scan = null;
            source.busy = false;
            source.at = NEVER;
        }
        for (Known one : known.values()) one.at = NEVER;
        spell = NEVER;
        run(was);
    }

    /** Something may be otherwise now: the network, or the saved pages. */
    void nudge() {
        if (running) tick();
    }

    /** Pages that were looked at to the end. */
    int done() {
        int n = 0;
        for (Source source : sources) if (source.at != NEVER) n++;
        return n;
    }

    /** The first round is not over, or somebody has asked for another. */
    boolean busy() {
        return running && done() < sources.size();
    }

    boolean lookedAt(String page) {
        for (Source source : sources) if (source.page.equals(page)) return source.at != NEVER;
        return false;
    }

    /** Whether something has played so short a time ago that it can be said to play. */
    static boolean fresh(long ago) {
        return ago < PLAYS_MS + 60_000;
    }

    /** The stream behind a page, when it was seen to play a short time ago. Else null. */
    Stream stream(String url, String id, String title) {
        Known one = known.get(url);
        return one == null || one.item == null || phone.now() - one.at > PLAYS_MS ? null : one.among.stream(one.item, id, title);
    }

    /** When the page asked for that link. */
    long linkAt(String url) {
        Known one = known.get(url);
        return one == null || one.item == null ? 0 : one.item.at;
    }

    // The round

    private void tick() {
        handler.removeCallbacks(tick);
        if (!running) return;
        handler.postDelayed(tick, TICK_MS);
        if (!phone.mayLoad()) {
            rest();
            listener.changed();
            return;
        }
        long now = phone.now();
        List<Saved.Page> pages = onNow.marks.shown(store.saved(), now);
        sources.removeIf(source -> {
            boolean gone = pages.stream().noneMatch(page -> page.url.equals(source.page));
            if (gone) rest(source);
            return gone;
        });
        for (Saved.Page page : pages) if (sources.stream().noneMatch(source -> source.page.equals(page.url))) sources.add(new Source(page.url));
        for (Source source : sources) if (source.scan != null) source.scan.resume();
        List<OnNow.Entry> entries = onNow.entries(now);
        entries.removeIf(entry -> entry.soon || onNow.marks.isHidden(entry, now));
        for (OnNow.Entry entry : entries) if (now - entry.seen() > PLAYS_MS) again(entry.ways.get(0));
        for (OnNow.Entry entry : entries) for (OnNow.Way way : entry.ways) if (now - way.seen > OTHERS_MS) again(way);
        for (Source source : sources) if (!source.busy && (now - source.at > PAGE_MS || onNow.hasBegun(source.page, source.at, now))) look(source);
        next();
        listener.changed();
    }

    /** Closes all pages; what is not done begins again with the next tick. */
    private void rest() {
        for (Source source : sources) rest(source);
        for (Job job : new ArrayList<>(waiting)) job.cancel();
        for (Job job : new ArrayList<>(going)) job.cancel();
        asked.clear();
    }

    private void rest(Source source) {
        if (source.scan != null) source.scan.pause();
        if (source.job == null) return;
        source.job.cancel();
        source.job = null;
        source.busy = false;
    }

    private Job ask(Rank rank, String url, String from, boolean anew, LinkCheck.Done done) {
        Job job = new Job(rank, url, from, anew, done);
        waiting.add(job);
        handler.removeCallbacks(next);
        handler.post(next);
        return job;
    }

    /** Whether something that is in the list still plays. */
    private void again(OnNow.Way way) {
        if (!asked.add(way.url)) return;
        ask(Rank.PLAYED, way.url, way.from, true, new LinkCheck.Done() {
            private boolean second;

            @Override
            public void trying() {
            }

            @Override
            public void done(Found among, Found.Item item, boolean again, PageLinks links) {
                asked.remove(way.url);
                OnNow.Way there = onNow.at(way.url);
                if (there == null) return;
                if (again && !second) {
                    second = true;
                    asked.add(way.url);
                    ask(Rank.PLAYED, way.url, way.from, true, this);
                } else if (item != null) {
                    onNow.plays(there.seen(live(item), height(item), length(item), phone.now()));
                } else {
                    onNow.gone(way.url);
                }
                listener.changed();
            }
        });
    }

    private void look(Source source) {
        source.busy = true;
        source.scan = null;
        source.listed = 0;
        source.job = ask(Rank.PAGE, source.page, null, true, new LinkCheck.Done() {
            @Override
            public void trying() {
            }

            @Override
            public void done(Found among, Found.Item item, boolean again, PageLinks links) {
                source.job = null;
                if (again && !source.second) {
                    source.second = true;
                    look(source);
                    return;
                }
                source.second = false;
                if (item != null) {
                    Saved saved = store.saved();
                    String name = "";
                    for (Saved.Page page : saved.pages) if (page.url.equals(source.page)) name = page.name;
                    onNow.plays(new OnNow.Way(source.page, null, Title.of(List.of(name), among.title), "", live(item), height(item), length(item), phone.now(), List.of(source.page)));
                } else if (links != null) {
                    onNow.gone(source.page, source.page);
                }
                if (links == null || links.links.isEmpty()) over(source);
                else scan(source, links);
                listener.changed();
            }
        });
    }

    private void scan(Source source, PageLinks links) {
        Set<String> worked = Set.copyOf(store.saved().worked(source.page));
        // One that plays something itself is no list of links to players: what it links to is worth a look, but nothing behind that.
        boolean itself = onNow.at(source.page) != null;
        source.scan = new LinkScan(source.page, worked, (url, from, done) -> {
            Job job = ask(worked.contains(url) || onNow.at(url) != null ? Rank.PLAYED : Rank.LINK, url, from, false, !itself ? done : new LinkCheck.Done() {
                @Override
                public void trying() {
                    done.trying();
                }

                @Override
                public void done(Found among, Found.Item item, boolean again, PageLinks links) {
                    done.done(among, item, again, null);
                }
            });
            return job::cancel;
        }, new LinkScan.Listener() {
            @Override
            public void changed() {
                scanned(source);
            }

            @Override
            public void ready(LinkScan.Row top, LinkScan.Row stream) {
            }
        }, ONE_SITE, EACH);
        source.scan.add(links);
        soon(source);
    }

    /** What the pages say will begin. */
    private void soon(Source source) {
        List<OnNow.Way> soon = new ArrayList<>();
        for (LinkScan.Row row : source.scan == null ? List.<LinkScan.Row>of() : source.scan.soon(phone.now())) {
            String[] said = said(row, true, "");
            if (Title.saysSomething(said[0])) soon.add(new OnNow.Way(row.url, source.scan.from(row), said[0], said[1], true, 0, 0, phone.now(), List.of(source.page)).under(over(row, true, said[1])).starting(row.starts));
        }
        onNow.soon(source.page, soon);
    }

    /** What stands above the topic. */
    private static String over(LinkScan.Row row, boolean own, String topic) {
        return own ? Title.over(row.names(), topic, row.top().heading, row.top().over) : "";
    }

    /** @return the name and the topic */
    private static String[] said(LinkScan.Row row, boolean own, String title) {
        List<String> names = own ? row.names() : List.of(row.name);
        return Title.apart(Title.of(names, title), own ? Title.topic(names, title, row.top().heading) : "");
    }

    private void scanned(Source source) {
        LinkScan scan = source.scan;
        if (scan == null || !source.busy) return;
        boolean over = running && !scan.busy();
        // What is further on may be the site's own channel. When that shows later, its name is put right.
        if (over) source.listed = 0;
        int before = source.listed;
        for (; source.listed < scan.found.size(); source.listed++) {
            LinkScan.Row row = scan.found.get(source.listed);
            if (row.above != null && !over && !scan.sure()) break;
            list(source, row);
        }
        if (over) over(source);
        else if (source.listed > before) listener.changed();
    }

    private void list(Source source, LinkScan.Row row) {
        Known one = known.get(row.url);
        if (one != null && one.item == null) return;          // over since
        boolean own = source.scan.own(row);
        String[] said = said(row, own, row.among.title);
        onNow.plays(new OnNow.Way(row.url, source.scan.from(row), said[0], said[1], live(row.item), height(row.item), length(row.item),
                one == null ? phone.now() : one.at, List.of(source.page)).under(over(row, own, said[1])).starting(row.starts));
    }

    private void over(Source source) {
        source.busy = false;
        source.at = phone.now();
        if (source.scan != null) {
            store.saved(store.saved().worked(source.page, source.scan.ways()));
            soon(source);
            for (OnNow.Way way : onNow.ways()) if (!way.url.equals(source.page) && !source.scan.mayLeadTo(way.url)) onNow.gone(way.url, source.page);
        }
        source.scan = null;
        if (roundAt != NEVER && sources.stream().noneMatch(one -> one.busy)) {
            Report.say("on now: " + sources.size() + " saved pages, " + roundOpened + " opened in " + (phone.now() - roundAt) / 1_000 + " s, " + (phone.received() - roundBytes >> 20) + " MB, "
                    + onNow.ways().size() + " play");
            roundAt = NEVER;
        }
        listener.changed();
    }

    // Who comes next

    private void next() {
        handler.removeCallbacks(next);
        while (running) {
            Job job = pick();
            if (job == null) return;
            waiting.remove(job);
            going.add(job);
            start(job);
        }
    }

    private Job pick() {
        long now = phone.now();
        if (now - spell > SPELL_MS) {
            spell = now;
            opened = 0;
            bytesBefore = phone.received();
        }
        boolean spent = opened >= PAGES_A_SPELL || phone.received() - bytesBefore > (phone.sparing() ? BYTES_OF_MOBILE_DATA : BYTES_A_SPELL);
        int open = 0;
        for (Job job : going) if (!job.light) open++;
        boolean full = spent || open >= (phone.tight() ? 1 : AT_ONCE);
        // A saved page and a link in turn, so that the first streams come before all pages are read.
        Rank[] order = last == Rank.PAGE ? new Rank[]{Rank.PLAYED, Rank.LINK, Rank.PAGE} : new Rank[]{Rank.PLAYED, Rank.PAGE, Rank.LINK};
        for (Rank rank : order) {
            for (Job job : waiting) {
                if (job.rank != rank || beingLookedAt(job.url)) continue;
                if (isKnown(job)) return job;
                if (mayAsk(job)) {
                    if (going.size() < ASKED_AT_ONCE) return job;
                    continue;          // its turn comes: no reason to open its page
                }
                if (full) continue;
                if (mayOpen(job, now)) return job;
            }
        }
        return null;
    }

    /** Its answer will do for both. */
    private boolean beingLookedAt(String url) {
        for (Job job : going) if (job.url.equals(url)) return true;
        return false;
    }

    private boolean isKnown(Job job) {
        Known one = known.get(job.url);
        if (job.anew || one == null) return false;
        long at = begins.getOrDefault(job.url, 0L);
        boolean begun = one.item == null && at > one.at && at <= phone.now();
        return !begun && phone.now() - one.at < (one.item != null ? OTHERS_MS : NOTHING_MS);
    }

    /** The stream itself, without its page. */
    private boolean mayAsk(Job job) {
        Known one = known.get(job.url);
        return job.anew && !job.whole && one != null && one.item != null;
    }

    private boolean mayOpen(Job job, long now) {
        int same = 0;
        String host = Urls.host(job.url);
        for (Job other : going) if (!other.light && Urls.sameSite(host, Urls.host(other.url))) same++;
        if (same >= ONE_SITE) return false;
        long left = SITE_PAUSE_MS - (SystemClock.elapsedRealtime() - sites.getOrDefault(host, NEVER));
        if (left <= 0) return true;
        handler.removeCallbacks(next);
        handler.postDelayed(next, left);
        return false;
    }

    private void start(Job job) {
        Known one = known.get(job.url);
        if (isKnown(job)) {
            job.light = true;
            handler.post(() -> finish(job, one.among, one.item, false, one.links));
        } else if (mayAsk(job)) {
            job.light = true;
            job.stop = eyes.again(one.among, one.item, job.url, plays -> {
                if (!going.contains(job)) return;
                if (plays) {
                    one.at = phone.now();
                    finish(job, one.among, one.item, false, one.links);
                    return;
                }
                going.remove(job);
                job.whole = true;
                job.light = false;
                waiting.add(0, job);
                next();
            });
        } else {
            open(job);
        }
    }

    private void open(Job job) {
        last = job.rank;
        opened++;
        if (roundAt == NEVER) {
            roundAt = phone.now();
            roundBytes = phone.received();
            roundOpened = 0;
        }
        roundOpened++;
        sites.put(Urls.host(job.url), SystemClock.elapsedRealtime());
        job.stop = eyes.check(job.url, job.from, new LinkCheck.Done() {
            @Override
            public void trying() {
                job.light = true;
                job.done.trying();
                next();
            }

            @Override
            public void done(Found among, Found.Item item, boolean again, PageLinks links) {
                if (!again || item != null) {
                    Known now = new Known();
                    now.among = among;
                    now.item = item;
                    now.links = links;
                    now.at = phone.now();
                    known.put(job.url, now);
                }
                if (links != null) for (PageLinks.Link link : links.links) if (link.starts > 0) begins.put(link.url, link.starts);
                finish(job, among, item, again, links);
            }
        });
    }

    private void finish(Job job, Found among, Found.Item item, boolean again, PageLinks links) {
        if (!going.remove(job)) return;
        job.done.done(among, item, again, links);
        next();
    }

    private static boolean live(Found.Item item) {
        return item.facts != null && item.facts.live;
    }

    private static int height(Found.Item item) {
        return item.facts == null ? 0 : item.facts.height;
    }

    private static long length(Found.Item item) {
        return item.facts == null ? 0 : item.facts.ms;
    }
}
