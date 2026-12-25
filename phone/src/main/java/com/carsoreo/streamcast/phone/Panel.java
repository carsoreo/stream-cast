package com.carsoreo.streamcast.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.Marks;
import com.carsoreo.streamcast.link.PageLinks;
import com.carsoreo.streamcast.link.Saved;
import com.carsoreo.streamcast.link.Urls;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Over the page: the streams behind its links, the pages somebody has saved, or what plays on all of those. */
final class Panel implements LinkScan.Listener {

    interface Browser {
        WebView web();

        String title();

        /** @param from the page with the link, or null */
        void open(String url, String from);

        void play(Found among, Found.Item item, String title, String page, String from);

        void play(Tries tries);

        /** It is there now, or gone. */
        void panelChanged();
    }

    private enum Shows { NOTHING, NOW, SAVED, STREAMS }

    private enum Kind { STREAM, UNKNOWN, HOW_MANY_WITHOUT, WITHOUT }

    private static final class Line {
        final Kind kind;
        /** Null for HOW_MANY_WITHOUT. */
        final LinkScan.Row row;

        Line(Kind kind, LinkScan.Row row) {
            this.kind = kind;
            this.row = row;
        }
    }

    /** Many pages bring their links after they are loaded. */
    private static final int[] LOOK_AGAIN_MS = {0, 1_500, 4_000, 8_000};

    private final Activity activity;
    private final Store store;
    private final Browser browser;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final String script;
    private final View view, save, tabs, head, tabNow, tabSaved;
    private final ListView list;
    private final NowList now;
    private final TextView title, status, empty;
    private final Rows adapter = new Rows();
    private Shows shows = Shows.NOTHING;
    /** What the browser knows of. */
    private Shows told = Shows.NOTHING;
    private LinkScan scan;
    private List<Line> lines = List.of();
    /** Also the links without a stream. */
    private boolean allShown;
    /** A page is on its way: the links in the browser are still those of the one before. */
    private boolean coming;
    private boolean away;
    /** So many streams of this scan are written down for the next time. */
    private int kept;
    /** The page whose stream the TV shows, or null. */
    private String onTv;

    Panel(Activity activity, Store store, Browser browser) {
        this.activity = activity;
        this.store = store;
        this.browser = browser;
        script = PageWatch.asset(activity, "links.js");
        view = activity.findViewById(R.id.panel);
        save = activity.findViewById(R.id.panel_save);
        title = activity.findViewById(R.id.panel_title);
        status = activity.findViewById(R.id.panel_status);
        empty = activity.findViewById(R.id.panel_empty);
        tabs = activity.findViewById(R.id.tabs);
        head = activity.findViewById(R.id.panel_head);
        tabNow = activity.findViewById(R.id.tab_now);
        tabSaved = activity.findViewById(R.id.tab_saved);
        tabNow.setOnClickListener(v -> showNow());
        tabSaved.setOnClickListener(v -> showSaved());
        now = new NowList(activity, store, new NowList.Host() {
            @Override
            public void play(Tries tries) {
                browser.play(tries);
            }

            @Override
            public void open(String url, String from) {
                openPage(url, from);
            }
        });
        list = activity.findViewById(R.id.panel_list);
        list.setAdapter(adapter);
        list.setOnItemClickListener((l, v, at, id) -> tapped(at));
        list.setOnItemLongClickListener((l, v, at, id) -> held(at));
        save.setOnClickListener(v -> {
            store.saved(store.saved().with(browser.web().getUrl(), browser.title()));
            show();
            browser.panelChanged();
        });
    }

    void onTv(String page) {
        now.onTv(page);
        if (Objects.equals(page, onTv)) return;
        onTv = page;
        if (shows == Shows.STREAMS) show();
    }

    /** The saved pages, or what plays on them. */
    boolean showsSaved() {
        return shows == Shows.SAVED || shows == Shows.NOW;
    }

    boolean showsNow() {
        return shows == Shows.NOW;
    }

    boolean showsStreams() {
        return shows == Shows.STREAMS;
    }

    boolean visible() {
        return shows != Shows.NOTHING;
    }

    /** The button in the bar: there, or away again. */
    void toggleSaved() {
        if (showsSaved()) hide();
        else if (canSave() || store.saved().pages.isEmpty()) showSaved();
        else showNow();
    }

    void showNow() {
        stop();
        shows = Shows.NOW;
        show();
    }

    /** Somebody has changed the favorites. */
    void marksChanged() {
        now.changedOutside();
    }

    /** Pages have come from a file. */
    void added() {
        showNow();
        now.changedOutside();
        browser.panelChanged();
    }

    private void showSaved() {
        stop();
        shows = Shows.SAVED;
        show();
    }

    void toggleStreams() {
        if (shows == Shows.STREAMS) {
            hide();
            return;
        }
        String url = browser.web().getUrl();
        if (!Urls.isWeb(url)) return;
        if (scan != null && !PageLinks.samePage(scan.page, url)) scan = null;
        allShown = false;
        coming = false;
        shows = Shows.STREAMS;
        show();
        if (scan != null) scan.resume();
        collect();
    }

    void arrange(boolean wide) {
        now.arrange(wide);
    }

    /** The button of the phone. */
    void back() {
        if (shows != Shows.NOW || !now.back()) hide();
    }

    void hide() {
        if (!visible()) return;
        stop();
        shows = Shows.NOTHING;
        show();
    }

    private void stop() {
        handler.removeCallbacksAndMessages(null);
        if (scan != null) scan.pause();
    }

    /** The app is no longer on the screen, or back. */
    void away(boolean now) {
        away = now;
        if (now) {
            stop();
            this.now.open(false);
        } else if (shows == Shows.NOW) this.now.open(true);
        else if (shows == Shows.STREAMS && !coming) {
            if (scan != null) scan.resume();
            collect();
        }
    }

    /** Opens a page and shows what is behind its links. */
    void openStreams(String url) {
        stop();
        scan = null;
        allShown = false;
        coming = true;
        shows = Shows.STREAMS;
        browser.open(url, null);
        show();
    }

    /** @return whether it is this panel that loads anew */
    boolean reload() {
        if (shows == Shows.NOW) now.reload();
        if (shows != Shows.STREAMS) return shows == Shows.NOW;
        String url = scan != null ? scan.page : browser.web().getUrl();
        if (url != null) openStreams(url);
        return true;
    }

    /** The page in the browser is another one now. */
    void pageStarted(String url) {
        if (shows != Shows.STREAMS) return;
        coming = false;
        if (scan != null && !PageLinks.samePage(scan.page, url)) {
            scan.pause();
            scan = null;
        }
        show();
        if (!away) collect();
    }

    void pageFinished() {
        if (shows == Shows.STREAMS && !coming && !away) collect();
    }

    private void collect() {
        handler.removeCallbacksAndMessages(null);
        for (int ms : LOOK_AGAIN_MS) handler.postDelayed(this::collectNow, ms);
    }

    private void collectNow() {
        WebView web = browser.web();
        String page = web.getUrl();
        if (!Urls.isWeb(page)) return;
        web.evaluateJavascript(script, answer -> {
            if (shows != Shows.STREAMS || coming || away || web != browser.web() || !page.equals(web.getUrl())) return;
            if (scan == null) {
                scan = new LinkScan(activity, page, store.saved().worked(page), this);
                kept = 0;
            }
            scan.add(Ads.links(page, String.valueOf(answer)));
        });
    }

    @Override
    public void changed() {
        if (scan != null && scan.found.size() > kept) {
            kept = scan.found.size();
            store.saved(store.saved().worked(scan.page, scan.ways()));
        }
        if (shows == Shows.STREAMS) show();
    }

    @Override
    public void ready(LinkScan.Row top, LinkScan.Row stream) {
        if (shows != Shows.STREAMS) return;
        if (stream == null) Toast.makeText(activity, R.string.no_stream, Toast.LENGTH_SHORT).show();
        else play(stream);
    }

    private void play(LinkScan.Row stream) {
        LinkScan.Row top = stream.top();
        browser.play(stream.among, stream.item, stream == top ? top.name : top.name + " · " + stream.name, stream.url, scan.from(stream));
    }

    private void openPage(String url, String from) {
        hide();
        browser.open(url, from);
    }

    private void tapped(int at) {
        if (shows == Shows.SAVED) {
            openStreams(store.saved().pages.get(at).url);
            return;
        }
        Line line = lines.get(at);
        switch (line.kind) {
            case STREAM:
                scan.unwant();
                play(line.row);
                break;
            case UNKNOWN:
                scan.want(line.row);
                break;
            case HOW_MANY_WITHOUT:
                allShown = !allShown;
                show();
                break;
            default:
                openPage(line.row.url, scan.page);
        }
    }

    private boolean held(int at) {
        if (shows == Shows.STREAMS) {
            LinkScan.Row row = lines.get(at).row;
            if (row != null) openPage(row.url, scan.from(row));
            return true;
        }
        Saved.Page page = store.saved().pages.get(at);
        Marks marks = store.onNow().marks;
        Marks.Hidden hidden = marks.page(page.url, System.currentTimeMillis());
        List<CharSequence> what = new ArrayList<>();
        for (int name : new int[]{R.string.open_page_only, R.string.rename, R.string.remove}) what.add(activity.getString(name));
        if (hidden != null) what.add(activity.getString(R.string.in_on_now));
        else for (int name : new int[]{R.string.not_in_on_now_today, R.string.not_in_on_now}) what.add(activity.getString(name));
        new AlertDialog.Builder(activity).setTitle(page.name).setItems(what.toArray(new CharSequence[0]), (d, i) -> {
            if (i == 0) openPage(page.url, null);
            else if (i == 1) rename(page);
            else if (i == 2) remove(page);
            else if (hidden != null) marks.show(hidden);
            else marks.hidePage(page.url, i == 3 ? Marks.endOfDay(System.currentTimeMillis(), ZoneId.systemDefault()) : 0);
            store.keepOnNow();
            if (visible()) show();
        }).show();
        return true;
    }

    private void remove(Saved.Page page) {
        store.saved(store.saved().without(page.url));
        browser.panelChanged();
    }

    private void rename(Saved.Page page) {
        EditText field = new EditText(activity);
        field.setText(page.name);
        field.setSingleLine();
        field.selectAll();
        field.setBackgroundResource(R.drawable.button_quiet);
        int gap = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        field.setPadding(gap * 2 / 3, gap / 2, gap * 2 / 3, gap / 2);
        FrameLayout around = new FrameLayout(activity);
        around.setPadding(gap, gap * 2 / 3, gap, gap / 3);
        around.addView(field);
        new AlertDialog.Builder(activity).setTitle(R.string.rename).setView(around).setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.ok, (d, i) -> {
            String name = field.getText().toString().trim();
            if (!name.isEmpty()) store.saved(store.saved().renamed(page.url, name));
            show();
        }).show();
    }

    /** Streams first and in the order they were found, so that none moves away under a finger. */
    private List<Line> lines() {
        List<Line> lines = new ArrayList<>();
        for (LinkScan.Row row : scan.found) lines.add(new Line(Kind.STREAM, row));
        for (LinkScan.Row row : scan.open()) lines.add(new Line(Kind.UNKNOWN, row));
        List<LinkScan.Row> without = scan.without();
        if (!without.isEmpty()) lines.add(new Line(Kind.HOW_MANY_WITHOUT, null));
        if (allShown) for (LinkScan.Row row : without) lines.add(new Line(Kind.WITHOUT, row));
        return lines;
    }

    private boolean canSave() {
        String url = browser.web().getUrl();
        return Urls.isWeb(url) && !store.saved().has(url);
    }

    private void show() {
        lines = shows == Shows.STREAMS && scan != null ? lines() : List.of();
        view.setVisibility(visible() ? View.VISIBLE : View.GONE);
        tabs.setVisibility(showsSaved() ? View.VISIBLE : View.GONE);
        tabNow.setSelected(shows == Shows.NOW);
        tabSaved.setSelected(shows == Shows.SAVED);
        head.setVisibility(shows == Shows.STREAMS || shows == Shows.SAVED && canSave() ? View.VISIBLE : View.GONE);
        title.setVisibility(shows == Shows.STREAMS ? View.VISIBLE : View.GONE);
        list.setVisibility(shows == Shows.NOW ? View.GONE : View.VISIBLE);
        now.open(shows == Shows.NOW && !away);
        if (shows == Shows.SAVED) {
            status.setText(canSave() ? browser.title() : "");
            save.setVisibility(canSave() ? View.VISIBLE : View.GONE);
            empty.setText(R.string.nothing_saved);
            empty.setVisibility(store.saved().pages.isEmpty() ? View.VISIBLE : View.GONE);
        } else if (shows == Shows.STREAMS) {
            boolean none = lines.isEmpty();
            title.setText(coming ? activity.getString(R.string.sent) : browser.title());
            int streams = none ? 0 : scan.found.size();
            String words = none ? "" : activity.getResources().getQuantityString(R.plurals.streams, streams, streams);
            if (!none && scan.busy()) words += "  ·  " + activity.getString(R.string.checked, scan.checked());
            status.setText(words);
            save.setVisibility(View.GONE);
            empty.setText(scan == null ? R.string.sent : R.string.no_links);
            empty.setVisibility(none ? View.VISIBLE : View.GONE);
        }
        status.setVisibility(status.length() == 0 ? View.GONE : View.VISIBLE);
        adapter.notifyDataSetChanged();
        if (shows == told) return;
        told = shows;
        browser.panelChanged();
    }

    private final class Rows extends BaseAdapter {
        @Override
        public int getCount() {
            return shows == Shows.SAVED ? store.saved().pages.size() : lines.size();
        }

        @Override
        public Object getItem(int at) {
            return null;
        }

        @Override
        public long getItemId(int at) {
            return at;
        }

        @Override
        public View getView(int at, View old, ViewGroup parent) {
            View row = old != null ? old : activity.getLayoutInflater().inflate(R.layout.row, parent, false);
            TextView name = row.findViewById(R.id.row_name), below = row.findViewById(R.id.row_below);
            View play = row.findViewById(R.id.row_play);
            if (shows == Shows.SAVED) {
                Saved.Page page = store.saved().pages.get(at);
                name.setText(page.name);
                name.setTextColor(activity.getColor(R.color.text));
                Marks.Hidden hidden = store.onNow().marks.page(page.url, System.currentTimeMillis());
                below.setText(Urls.host(page.url) + (hidden == null ? "" : "  ·  " + activity.getString(hidden.until == 0 ? R.string.page_hidden : R.string.page_hidden_today)));
                below.setTextColor(activity.getColor(R.color.text_quiet));
                below.setVisibility(View.VISIBLE);
                play.setVisibility(View.GONE);
                return row;
            }
            Line line = lines.get(at);
            boolean stream = line.kind == Kind.STREAM, unknown = line.kind == Kind.UNKNOWN;
            name.setText(line.row == null ? activity.getString(R.string.without, scan.without().size()) : stream ? line.row.top().name : line.row.name);
            name.setTextColor(activity.getColor(stream || unknown ? R.color.text : R.color.text_quiet));
            boolean on = stream && line.row.url.equals(onTv);
            below.setText(on ? activity.getString(R.string.channel) : stream ? line.row.way() : unknown && scan.busy(line.row) ? activity.getString(R.string.checking) : "");
            below.setTextColor(activity.getColor(on || unknown && scan.isWanted(line.row) ? R.color.accent_text : R.color.text_quiet));
            below.setVisibility(below.length() == 0 ? View.GONE : View.VISIBLE);
            play.setVisibility(stream ? View.VISIBLE : View.GONE);
            return row;
        }
    }
}
