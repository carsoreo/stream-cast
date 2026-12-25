package com.carsoreo.streamcast.phone;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.Marks;
import com.carsoreo.streamcast.link.OnNow;
import com.carsoreo.streamcast.link.Saved;
import com.carsoreo.streamcast.link.Stream;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/** What plays on all saved pages, in one list. */
final class NowList implements Rounds.Phone, Rounds.Eyes, Tries.Memory {

    interface Host {
        void play(Tries tries);

        void open(String url, String from);
    }

    private enum Kind { GROUP, WORD, ENTRY, HOW_MANY_WITHOUT, WITHOUT, HOW_MANY_HIDDEN, HIDDEN }

    private static final class Line {
        final Kind kind;
        /** The same for as long as it is there: then the list stays where it is when others come and go above. */
        final String id;
        OnNow.Group group;
        OnNow.Entry entry;
        Saved.Page page;
        Marks.Hidden hidden;
        int number;

        Line(Kind kind, String id) {
            this.kind = kind;
            this.id = kind + id;
        }
    }

    /** News is collected for so long. */
    private static final int SHOW_MS = 700;
    private static final int KEEP_MS = 60_000;
    private static final int MOST_NAMES = 2;
    /** What is searched for may be a word for the favorites from so many letters on. */
    private static final int SHORTEST_WORD = 2;

    private final Activity activity;
    private final Store store;
    private final OnNow onNow;
    private final Host host;
    private final Rounds rounds;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ConnectivityManager network;
    private final View bar, paused, anyway, topic, page;
    private final ImageButton find;
    private final TextView status, why, empty;
    private final EditText search;
    private final ListView list;
    private final Rows rows = new Rows();
    private final Map<String, Long> ids = new HashMap<>();
    private final Runnable show = this::show;
    private List<Line> lines = List.of();
    private Saved saved;
    private boolean open, allShown, hiddenShown, touched, soon, wide;
    /** The mobile network on which somebody wants it all the same, or null. Another day it is another one. */
    private Network allowed;
    private long keptAt;
    /** The page whose stream the TV shows, or null. */
    private String onTv;
    /** What {@link CastService#looking} said the last time. */
    private Set<String> looking = Set.of();

    private final ConnectivityManager.NetworkCallback changes = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onCapabilitiesChanged(Network now, NetworkCapabilities can) {
            handler.post(NowList.this::changedOutside);
        }

        @Override
        public void onLost(Network lost) {
            handler.post(NowList.this::changedOutside);
        }
    };

    @SuppressLint("ClickableViewAccessibility")          // it only looks on: the list does with a touch what it always does
    NowList(Activity activity, Store store, Host host) {
        this.activity = activity;
        this.store = store;
        this.host = host;
        saved = store.saved();
        onNow = store.onNow();
        rounds = new Rounds(store, onNow, this, this, this::changed);
        network = activity.getSystemService(ConnectivityManager.class);
        bar = activity.findViewById(R.id.now_bar);
        status = activity.findViewById(R.id.now_status);
        topic = activity.findViewById(R.id.now_topic);
        page = activity.findViewById(R.id.now_page);
        paused = activity.findViewById(R.id.now_paused);
        why = activity.findViewById(R.id.now_paused_why);
        anyway = activity.findViewById(R.id.now_anyway);
        find = activity.findViewById(R.id.now_find);
        search = activity.findViewById(R.id.now_search);
        empty = activity.findViewById(R.id.panel_empty);
        list = activity.findViewById(R.id.now_list);
        list.setAdapter(rows);
        list.setOnItemClickListener((l, v, at, id) -> tapped(lines.get(at)));
        list.setOnItemLongClickListener((l, v, at, id) -> held(lines.get(at)));
        // Nothing moves away under a finger.
        list.setOnTouchListener((v, event) -> {
            touched = event.getActionMasked() != MotionEvent.ACTION_UP && event.getActionMasked() != MotionEvent.ACTION_CANCEL;
            if (!touched) changed();
            return false;
        });
        topic.setOnClickListener(v -> group(false));
        page.setOnClickListener(v -> group(true));
        anyway.setOnClickListener(v -> {
            allowed = network.getActiveNetwork();
            rounds.nudge();
            show();
        });
        find.setOnClickListener(v -> {
            if (search.getVisibility() == View.VISIBLE) closeSearch();
            else openSearch();
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                if (open) show();
            }
        });
        search.setOnEditorActionListener((v, action, event) -> {
            keyboard(false);
            return true;
        });
    }

    // From the panel

    void open(boolean now) {
        if (open == now) return;
        open = now;
        for (View view : new View[]{bar, list, find}) view.setVisibility(now ? View.VISIBLE : View.GONE);
        place();
        if (now) {
            network.registerDefaultNetworkCallback(changes);
            show();
        } else {
            network.unregisterNetworkCallback(changes);
            handler.removeCallbacksAndMessages(null);
            closeSearch();
            paused.setVisibility(View.GONE);
            store.keepOnNow();
        }
        rounds.run(now);
    }

    /** Sideways there is little height: the bar goes next to the tabs, and the search takes its place. Above the keyboard there is room for one row. */
    void arrange(boolean wide) {
        this.wide = wide;
        activity.findViewById(R.id.tabs_gap).setVisibility(wide ? View.GONE : View.VISIBLE);
        place();
    }

    private void place() {
        ViewGroup tabs = activity.findViewById(R.id.tabs);
        boolean searching = search.getVisibility() == View.VISIBLE;
        move(search, wide, 1);
        move(bar, wide, 1 + ((ViewGroup) tabs.getParent()).indexOfChild(search));
        bar.setVisibility(open && !(wide && searching) ? View.VISIBLE : View.GONE);
    }

    /** @param at where it belongs when it has a row of its own */
    private void move(View view, boolean beside, int at) {
        ViewGroup tabs = activity.findViewById(R.id.tabs), panel = activity.findViewById(R.id.panel), now = (ViewGroup) view.getParent();
        if ((now == tabs) == beside) return;
        boolean focus = view.hasFocus();
        LinearLayout.LayoutParams size = (LinearLayout.LayoutParams) view.getLayoutParams();
        size.width = beside ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
        size.weight = beside ? 1 : 0;
        now.removeView(view);
        if (beside) tabs.addView(view, tabs.indexOfChild(find), size);
        else panel.addView(view, at, size);
        if (focus) view.requestFocus();
    }

    /** @return whether there was a search to leave */
    boolean back() {
        if (search.getVisibility() != View.VISIBLE) return false;
        closeSearch();
        return true;
    }

    void reload() {
        rounds.anew();
        show();
    }

    /** The network, or the saved pages. */
    void changedOutside() {
        if (!open) return;
        rounds.nudge();
        show();
    }

    /** While something is on the TV this comes every second. */
    void onTv(String page) {
        Set<String> looked = looking;
        looking = CastService.looking();
        if (Objects.equals(page, onTv) && looking.equals(looked)) return;
        onTv = page;
        if (open) show();
    }

    private boolean allowed() {
        return allowed != null && allowed.equals(network.getActiveNetwork());
    }

    // The search

    private void openSearch() {
        search.setVisibility(View.VISIBLE);
        place();
        find.setImageResource(R.drawable.ic_close);
        find.setContentDescription(activity.getString(R.string.close));
        search.requestFocus();
        keyboard(true);
    }

    private void closeSearch() {
        if (search.getVisibility() != View.VISIBLE) return;
        keyboard(false);
        search.setText("");
        find.setImageResource(R.drawable.ic_search);
        find.setContentDescription(activity.getString(R.string.search));
        search.setVisibility(View.GONE);
        place();
    }

    private void keyboard(boolean there) {
        InputMethodManager keyboard = activity.getSystemService(InputMethodManager.class);
        if (there) search.post(() -> keyboard.showSoftInput(search, 0));
        else keyboard.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    // The list

    private void group(boolean byPage) {
        store.byPage(byPage);
        show();
        list.setSelection(0);
    }

    private void changed() {
        if (!open || touched || soon) return;
        soon = true;
        handler.postDelayed(show, SHOW_MS);
    }

    private void show() {
        handler.removeCallbacks(show);
        soon = false;
        if (!open || touched) return;
        saved = store.saved();
        boolean byPage = store.byPage(), searching = search.length() > 0;
        lines = lines(byPage, searching);
        rows.notifyDataSetChanged();
        topic.setSelected(!byPage);
        page.setSelected(byPage);
        Set<String> entries = new LinkedHashSet<>();
        boolean soon = false;
        for (Line line : lines) if (line.kind == Kind.ENTRY) {
            if (line.entry.soon) soon = true;
            else entries.add(line.entry.id);
        }
        String words = activity.getResources().getQuantityString(R.plurals.streams, entries.size(), entries.size());
        boolean may = mayLoad();
        int pages = onNow.marks.shown(saved, now()).size();
        if (rounds.busy() && may) words += "  ·  " + activity.getResources().getQuantityString(R.plurals.pages_done, pages, rounds.done(), pages);
        status.setText(words);
        boolean none = network.getActiveNetwork() == null;
        paused.setVisibility(none || network.isActiveNetworkMetered() && !allowed() ? View.VISIBLE : View.GONE);
        why.setText(none ? R.string.no_network : R.string.mobile_data);
        anyway.setVisibility(none ? View.GONE : View.VISIBLE);
        empty.setText(saved.pages.isEmpty() ? R.string.nothing_saved : searching ? R.string.not_found : rounds.busy() && may ? R.string.checking : R.string.nothing_on);
        empty.setVisibility(entries.isEmpty() && !soon && (lines.isEmpty() || !allShown && !hiddenShown) ? View.VISIBLE : View.GONE);
        if (SystemClock.elapsedRealtime() - keptAt < KEEP_MS) return;
        keptAt = SystemClock.elapsedRealtime();
        store.keepOnNow();
    }

    private List<Line> lines(boolean byPage, boolean searching) {
        List<Line> lines = new ArrayList<>();
        Set<String> with = new LinkedHashSet<>();
        onNow.only(saved, now());
        String wanted = search.getText().toString().trim();
        if (wanted.length() >= SHORTEST_WORD) lines.add(new Line(Kind.WORD, ""));
        for (OnNow.Way way : onNow.ways()) with.addAll(way.pages);
        for (OnNow.Group group : onNow.groups(saved, byPage, search.getText().toString(), now())) {
            Line head = new Line(Kind.GROUP, group.kind + group.name);
            head.group = group;
            lines.add(head);
            for (OnNow.Entry entry : group.entries) {
                Line line = new Line(Kind.ENTRY, entry.id + (group.kind == OnNow.Kind.PAGE ? " " + group.name : ""));
                line.entry = entry;
                line.group = group;
                lines.add(line);
            }
        }
        if (searching) return lines;
        addFolded(lines, Kind.HOW_MANY_WITHOUT, without(with), allShown);
        List<Line> hidden = new ArrayList<>();
        for (Marks.Hidden one : onNow.marks.hidden(now())) {
            Line line = new Line(Kind.HIDDEN, one.page + one.title + one.until);
            line.hidden = one;
            hidden.add(line);
        }
        addFolded(lines, Kind.HOW_MANY_HIDDEN, hidden, hiddenShown);
        return lines;
    }

    /** One line for all of them, until somebody wants to see them. */
    private static void addFolded(List<Line> lines, Kind kind, List<Line> some, boolean shown) {
        if (some.isEmpty()) return;
        Line all = new Line(kind, "");
        all.number = some.size();
        lines.add(all);
        if (shown) lines.addAll(some);
    }

    /** The pages on which nothing plays. */
    private List<Line> without(Set<String> with) {
        List<Line> without = new ArrayList<>();
        for (Saved.Page page : onNow.marks.shown(saved, now())) {
            if (with.contains(page.url) || !rounds.lookedAt(page.url)) continue;
            Line line = new Line(Kind.WITHOUT, page.url);
            line.page = page;
            without.add(line);
        }
        return without;
    }

    private void tapped(Line line) {
        switch (line.kind) {
            case ENTRY:
                if (line.entry.soon) openPage(line.entry);
                else play(line.entry, line.entry.ways);
                break;
            case HOW_MANY_WITHOUT:
                allShown = !allShown;
                show();
                break;
            case WITHOUT:
                host.open(line.page.url, null);
                break;
            case HOW_MANY_HIDDEN:
                hiddenShown = !hiddenShown;
                show();
                break;
            case HIDDEN:
                marked(() -> onNow.marks.show(line.hidden));
                break;
            case WORD:
                String word = search.getText().toString();
                marked(() -> {
                    if (onNow.marks.has(word)) onNow.marks.remove(word);
                    else onNow.marks.add(word);
                });
                break;
            default:
        }
    }

    /** What somebody has said about something counts at once. */
    private void marked(Runnable change) {
        change.run();
        store.keepOnNow();
        changedOutside();
    }

    private void openPage(OnNow.Entry entry) {
        host.open(entry.ways.get(0).url, entry.ways.get(0).from);
    }

    private void play(OnNow.Entry entry, List<OnNow.Way> ways) {
        host.play(new Tries(entry.title, ways, this, this));
    }

    private boolean held(Line line) {
        Map<CharSequence, Runnable> what = new LinkedHashMap<>();
        if (line.kind == Kind.ENTRY) {
            favourite(what, line.entry);
            what.put(activity.getString(R.string.open_page_only), () -> openPage(line.entry));
            hide(what, until -> onNow.marks.hide(line.entry, until));
            // With several pages somebody may want to choose.
            if (line.entry.ways.size() > 1 && !line.entry.soon) for (OnNow.Way way : line.entry.ways) {
                what.put(activity.getString(R.string.play_from, wayName(line.entry, way)), () -> {
                    List<OnNow.Way> first = new ArrayList<>(line.entry.ways);
                    first.remove(way);
                    first.add(0, way);
                    play(line.entry, first);
                });
            }
            choose(line.entry.title, what);
        } else if (line.kind == Kind.WITHOUT) {
            what.put(activity.getString(R.string.open_page_only), () -> tapped(line));
            hide(what, until -> onNow.marks.hidePage(line.page.url, until));
            choose(line.page.name, what);
        }
        return true;
    }

    private void favourite(Map<CharSequence, Runnable> what, OnNow.Entry entry) {
        if (entry.favourite) what.put(activity.getString(R.string.not_on_top), () -> marked(() -> onNow.marks.favourite(entry, false)));
        for (String word : entry.words) what.put(activity.getString(R.string.remove_word, word), () -> marked(() -> onNow.marks.remove(word)));
        if (entry.first()) return;
        Runnable itself = () -> marked(() -> onNow.marks.favourite(entry, true));
        what.put(activity.getString(R.string.keep_on_top), entry.teams.isEmpty() ? itself : () -> {
            // This match, or one of the two wherever they play.
            Map<CharSequence, Runnable> which = new LinkedHashMap<>();
            which.put(entry.title, itself);
            for (String team : entry.teams) which.put(team, () -> marked(() -> onNow.marks.add(team)));
            choose(activity.getString(R.string.keep_on_top), which);
        });
    }

    private void hide(Map<CharSequence, Runnable> what, LongConsumer hide) {
        what.put(activity.getString(R.string.hide_today), () -> marked(() -> hide.accept(Marks.endOfDay(now(), ZoneId.systemDefault()))));
        what.put(activity.getString(R.string.hide), () -> marked(() -> hide.accept(0)));
    }

    private void choose(CharSequence title, Map<CharSequence, Runnable> what) {
        List<Runnable> all = new ArrayList<>(what.values());
        new AlertDialog.Builder(activity).setTitle(title).setItems(what.keySet().toArray(new CharSequence[0]), (d, at) -> all.get(at).run()).show();
    }

    /** The page; numbered when it has several links to the same thing. */
    private String wayName(OnNow.Entry entry, OnNow.Way way) {
        String name = names(way.pages);
        int same = 0, at = 0;
        for (OnNow.Way one : entry.ways) {
            if (names(one.pages).equals(name)) same++;
            if (one == way) at = same;
        }
        return name + (same > 1 ? " (" + at + ")" : "") + (way.height > 0 ? "  ·  " + activity.getString(R.string.lines, way.height) : "");
    }

    private String names(Set<String> pages) {
        List<String> names = new ArrayList<>();
        for (Saved.Page page : saved.pages) if (pages.contains(page.url)) names.add(page.name);
        int more = names.size() - MOST_NAMES;
        return String.join(", ", more > 0 ? names.subList(0, MOST_NAMES) : names) + (more > 0 ? " +" + more : "");
    }

    /** What is searched for is a favorite already. */
    private boolean isWord() {
        return onNow.marks.has(search.getText().toString());
    }

    private String name(Line line) {
        switch (line.kind) {
            case ENTRY:
                return line.entry.title;
            case WITHOUT:
                return line.page.name;
            case WORD:
                return activity.getString(isWord() ? R.string.remove_word : R.string.add_word, search.getText().toString().trim());
            case HIDDEN:
                return line.hidden.page == null ? line.hidden.title : names(Set.of(line.hidden.page));
            default:
                return activity.getResources().getQuantityString(line.kind == Kind.HOW_MANY_HIDDEN ? R.plurals.hidden : R.plurals.pages_without, line.number, line.number);
        }
    }

    private String below(Line line) {
        OnNow.Entry entry = line.entry;
        List<String> words = new ArrayList<>();
        long starts = entry.starts();
        if (!entry.soon) words.add(activity.getString(entry.live() ? R.string.live : R.string.video));
        if (starts > now()) words.add(starts(starts));
        if (line.group.kind != OnNow.Kind.TOPIC && !entry.topic.isEmpty()) words.add(entry.topic);
        if (entry.height() > 0) words.add(activity.getString(R.string.lines, entry.height()));
        if (!entry.soon) words.add(ago(now() - entry.seen()));
        int others = entry.pages().size() - 1;
        if (line.group.kind != OnNow.Kind.PAGE) words.add(names(entry.pages()));
        else if (others > 0) words.add("+" + others);          // where it is said already
        return String.join("  ·  ", words);
    }

    private String starts(long at) {
        long minutes = (at - now() + 59_999) / 60_000;
        return minutes < 60 ? activity.getString(R.string.starts_in, minutes) : activity.getString(R.string.starts, DateFormat.getTimeFormat(activity).format(new Date(at)));
    }

    private String ago(long ms) {
        long minutes = ms / 60_000;
        return minutes < 1 ? activity.getString(R.string.now) : minutes < 60 ? activity.getString(R.string.minutes, minutes) : minutes < 48 * 60 ? activity.getString(R.string.hours, minutes / 60)
                : activity.getString(R.string.days, minutes / 1_440);
    }

    private String name(OnNow.Group group) {
        switch (group.kind) {
            case TOPIC:
                return group.name;
            case PAGE:
                return names(Set.of(group.name));
            case FAVOURITES:
                return activity.getString(R.string.favourites);
            case MATCHES:
                return activity.getString(R.string.matches);
            case CHANNELS:
                return activity.getString(R.string.channels);
            case LIVE:
                return activity.getString(R.string.live);
            case SOON:
                return activity.getString(R.string.soon);
            default:
                return activity.getString(R.string.videos);
        }
    }

    private static boolean at(OnNow.Entry entry, Set<String> urls) {
        for (OnNow.Way way : entry.ways) if (urls.contains(way.url)) return true;
        return false;
    }

    private final class Rows extends BaseAdapter {
        @Override
        public int getCount() {
            return lines.size();
        }

        @Override
        public Object getItem(int at) {
            return null;
        }

        @Override
        public boolean hasStableIds() {
            return true;
        }

        @Override
        public long getItemId(int at) {
            return ids.computeIfAbsent(lines.get(at).id, id -> (long) ids.size());
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int at) {
            return lines.get(at).kind == Kind.GROUP ? 0 : 1;
        }

        @Override
        public boolean areAllItemsEnabled() {
            return false;
        }

        @Override
        public boolean isEnabled(int at) {
            return lines.get(at).kind != Kind.GROUP;
        }

        @Override
        public View getView(int at, View old, ViewGroup parent) {
            Line line = lines.get(at);
            View row = old != null ? old : activity.getLayoutInflater().inflate(line.kind == Kind.GROUP ? R.layout.group : R.layout.row, parent, false);
            if (line.kind == Kind.GROUP) {
                ((TextView) row).setText(name(line.group));
                return row;
            }
            TextView name = row.findViewById(R.id.row_name), below = row.findViewById(R.id.row_below);
            ImageView mark = row.findViewById(R.id.row_play);
            boolean entry = line.kind == Kind.ENTRY;
            boolean looking = entry && at(line.entry, CastService.looking()), on = entry && !looking && onTv != null && at(line.entry, Set.of(onTv));
            name.setText(name(line));
            name.setTextColor(activity.getColor(entry || line.kind == Kind.WORD ? R.color.text : R.color.text_quiet));
            below.setText(looking ? activity.getString(R.string.checking) : on ? activity.getString(R.string.channel) : entry ? below(line)
                    : line.kind == Kind.HIDDEN ? activity.getString(line.hidden.until == 0 ? R.string.hidden_for_good : R.string.hidden_today) : "");
            below.setTextColor(activity.getColor(looking || on ? R.color.accent_text : R.color.text_quiet));
            below.setMaxLines(2);
            below.setVisibility(below.length() == 0 ? View.GONE : View.VISIBLE);
            // What a tap does. Pale: not looked at since the app was open the last time.
            boolean plays = entry && !line.entry.soon, word = line.kind == Kind.WORD, hidden = line.kind == Kind.HIDDEN;
            mark.setVisibility(plays || word || hidden ? View.VISIBLE : View.GONE);
            mark.setImageResource(plays ? R.drawable.ic_cast : hidden ? R.drawable.ic_show : isWord() ? R.drawable.ic_star_full : R.drawable.ic_star);
            mark.setContentDescription(plays ? activity.getString(R.string.play_on_tv) : hidden ? activity.getString(R.string.show_again) : null);
            mark.setImageTintList(activity.getColorStateList(hidden ? R.color.text_quiet : R.color.accent_text));
            mark.setAlpha(plays && !Rounds.fresh(now() - line.entry.seen()) ? 0.4f : 1);
            return row;
        }
    }

    // For the rounds

    @Override
    public long now() {
        return System.currentTimeMillis();
    }

    @Override
    public long received() {
        return TrafficStats.getUidRxBytes(Process.myUid());
    }

    @Override
    public boolean mayLoad() {
        Session session = CastService.session();
        boolean needed = session != null && session.state != null && session.state.optBoolean("relayed");          // the stream on the TV goes through this phone
        return !needed && network.getActiveNetwork() != null && (allowed() || !network.isActiveNetworkMetered());
    }

    @Override
    public boolean sparing() {
        return network.isActiveNetworkMetered();
    }

    @Override
    public boolean tight() {
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        activity.getSystemService(ActivityManager.class).getMemoryInfo(memory);
        return memory.lowMemory;
    }

    @Override
    public Runnable check(String url, String from, LinkCheck.Done done) {
        return new LinkCheck(activity.getApplicationContext(), url, from, done)::cancel;
    }

    @Override
    public Runnable again(Found among, Found.Item item, String page, Consumer<Boolean> plays) {
        return LinkCheck.again(among, item, page, plays);
    }

    // For what is played

    @Override
    public Tries.Known stream(OnNow.Way way, String id, String title) {
        Stream stream = rounds.stream(way.url, id, title);
        return stream == null ? null : new Tries.Known(stream, rounds.linkAt(way.url));
    }

    @Override
    public void tried(OnNow.Way way, boolean worked) {
        onNow.tried(way.url, worked, now());
        store.keepOnNow();
    }

    @Override
    public void gone(OnNow.Way way) {
        onNow.gone(way.url);
        changed();
    }
}
