package com.carsoreo.streamcast.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.webkit.ConsoleMessage;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.Typed;
import com.carsoreo.streamcast.link.Urls;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** The browser, and the remote while something is on the TV. */
public final class MainActivity extends Activity {

    private static final int POPUP_MS = 6_000;
    private static final int PROBE_MS = 5_000;
    private static final int CRASH_MS = 60_000;
    /** The page's word that a link was tapped may come after the window. */
    private static final int TAP_KNOWN_MS = 150;

    private Store store;
    private Connector connector;
    private Options options;
    private Transfer transfer;
    private WebView web;
    private PageWatch watch;
    private Panel panel;
    private FrameLayout page;
    private EditText address;
    private ProgressBar progress;
    private View popup, foundPanel, remote, remoteOptions;
    private TextView foundName, foundCount, remoteTitle, remoteStatus, remotePause, remoteLive, remoteStop;
    private SeekBar remoteSeek;
    private String popupUrl;
    /** What the bar stands for; it shows a shorter one until somebody types. */
    private String wanted = "";
    /** The status when the site has answered with an error and no page. */
    private int nothingThere;
    /** A video that fills the screen, or null. */
    private View whole;
    private WebChromeClient.CustomViewCallback wholeOver;
    private final Set<String> notLoaded = new HashSet<>();
    private boolean seeking;
    /** Something is on the TV. */
    private boolean casting;
    /** The keyboard is there. */
    private boolean typing;
    private long crashedAt = -CRASH_MS;
    private boolean away;
    /** The page to load as soon as somebody looks. */
    private String later;
    /** The page of the last time, behind the list with which the app starts: loaded when somebody wants to see it. */
    private String behind;
    private View notice, noticeReload;
    private TextView noticeText, noticeWhy;
    private final Runnable castChanged = this::showRemote;
    private final Runnable hidePopup = () -> popup.setVisibility(View.GONE);

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_main);
        store = new Store(this);
        connector = new Connector(this, store, this::showFound);
        options = new Options(this);
        Report.start(this);
        Ads.load(this);
        page = findViewById(R.id.page);
        address = findViewById(R.id.address);
        progress = findViewById(R.id.progress);
        popup = findViewById(R.id.popup);
        foundPanel = findViewById(R.id.found);
        foundName = findViewById(R.id.found_name);
        foundCount = findViewById(R.id.found_count);
        remote = findViewById(R.id.remote);
        remoteTitle = findViewById(R.id.remote_title);
        remoteStatus = findViewById(R.id.remote_status);
        remotePause = findViewById(R.id.remote_pause);
        remoteLive = findViewById(R.id.remote_live);
        remoteSeek = findViewById(R.id.remote_seek);

        notice = findViewById(R.id.notice);
        noticeText = findViewById(R.id.notice_text);
        noticeWhy = findViewById(R.id.notice_why);
        noticeReload = findViewById(R.id.notice_reload);

        findViewById(R.id.back).setOnClickListener(v -> onBackPressed());
        findViewById(R.id.list).setOnClickListener(v -> {
            if (behind == null) panel.toggleStreams();
            else panel.openStreams(behind);
        });
        findViewById(R.id.saved).setOnClickListener(v -> panel.toggleSaved());
        findViewById(R.id.reload).setOnClickListener(v -> {
            if (!panel.reload()) reload();
        });
        findViewById(R.id.more).setOnClickListener(this::showMenu);
        address.setOnFocusChangeListener((v, focus) -> {
            if (focus || address.getText().toString().equals(wanted)) address.setText(focus ? wanted : shortened(wanted));
            if (focus) address.post(address::selectAll);
        });
        noticeReload.setOnClickListener(v -> reload());
        address.setOnEditorActionListener((v, action, event) -> {
            panel.hide();
            open(Typed.address(address.getText().toString()));
            return true;
        });
        findViewById(R.id.popup_open).setOnClickListener(v -> {
            popup.setVisibility(View.GONE);
            open(popupUrl);
        });
        findViewById(R.id.found_list).setOnClickListener(v -> chooseStream());
        findViewById(R.id.cast).setOnClickListener(v -> castFirst(false));
        findViewById(R.id.cast).setOnLongClickListener(v -> {
            castFirst(true);
            return true;
        });
        remotePause.setOnClickListener(v -> {
            Session session = CastService.session();
            if (session == null) return;
            if (session.away()) session.bring();
            else session.command(session.field("state").equals("paused") ? "resume" : "pause", 0);
        });
        remoteOptions = findViewById(R.id.remote_options);
        remoteOptions.setOnClickListener(v -> options.show());
        remoteLive.setOnClickListener(v -> {
            if (CastService.session() != null) CastService.session().command("live", 0);
        });
        remoteStop = findViewById(R.id.remote_stop);
        remoteStop.setOnClickListener(v -> CastService.stop());
        remoteSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int to, boolean byHand) {
                if (byHand) remoteStatus.setText(CastService.clock(to));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                seeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                seeking = false;
                if (CastService.session() != null) CastService.session().command("seek", bar.getProgress());
            }
        });

        getWindow().getDecorView().setOnApplyWindowInsetsListener((v, insets) -> {
            keyboard(insets);
            return v.onApplyWindowInsets(insets);
        });

        PageWatch.watchServiceWorkers();
        startBrowser();
        panel = new Panel(this, store, new Panel.Browser() {
            @Override
            public WebView web() {
                return web;
            }

            @Override
            public String title() {
                return MainActivity.this.title();
            }

            @Override
            public void open(String url, String from) {
                MainActivity.this.open(url, from);
            }

            @Override
            public void play(Found among, Found.Item item, String title, String page, String from) {
                cast(among, item, title, page, from, false);
            }

            @Override
            public void play(Tries tries) {
                Toast.makeText(MainActivity.this, R.string.connecting, Toast.LENGTH_SHORT).show();
                connector.connect(false, tv -> {
                    askToNotify();
                    watch.pauseMedia();
                    CastService.play(MainActivity.this, tv, tries);
                });
            }

            @Override
            public void panelChanged() {
                // Afterwards: it may have made room for another page.
                page.post(() -> {
                    if (behind != null && !panel.visible()) MainActivity.this.open(behind);
                });
                page.setImportantForAccessibility(panel.visible() ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                showFound();
                showMarks();
            }
        });
        transfer = new Transfer(this, store, panel::added);
        // Opened again from the list of recent apps, the page shared back then is no longer the one to show.
        boolean again = saved != null || (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0;
        if (again || !openShared(getIntent())) {
            if (!store.saved().pages.isEmpty() && (saved == null || saved.getBoolean("on now"))) {
                behind = store.page();
                if (behind != null) wanted(behind);
                panel.showNow();
            } else {
                open(store.page());
            }
        }
        if (store.page() == null && web.getUrl() == null) showNotice(R.string.start, 0);
        arrange();
    }

    @Override
    protected void onSaveInstanceState(Bundle kept) {
        super.onSaveInstanceState(kept);
        kept.putBoolean("on now", panel.showsNow());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openShared(intent);
    }

    private boolean openShared(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return false;
        String url = Typed.address(intent.getStringExtra(Intent.EXTRA_TEXT));
        if (url != null) panel.hide();
        open(url);
        return url != null;
    }

    @Override
    protected void onStart() {
        super.onStart();
        CastService.watch(castChanged);
        away = false;
        showRemote();
        web.onResume();
        if (later != null) open(later);
        later = null;
        panel.away(false);
        connector.resume();
    }

    @Override
    protected void onStop() {
        super.onStop();
        web.onPause();
        away = true;
        leaveWhole();
        Report.keep();
        panel.away(true);
        CastService.unwatch(castChanged);
        options.hide();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        connector.close();
        web.destroy();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        CastService.notifyAgain();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent answer) {
        transfer.result(request, result, answer);
    }

    @Override
    public void onConfigurationChanged(Configuration now) {
        super.onConfigurationChanged(now);
        arrange();
        showRemote();
    }

    private boolean wide() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    @SuppressWarnings("deprecation")          // the new way starts with Android 11
    private void keyboard(WindowInsets insets) {
        boolean now = insets.getSystemWindowInsetBottom() > insets.getStableInsetBottom();
        if (now == typing) return;
        typing = now;
        showRemote();          // at once: in a field that has no height for a moment, nobody can type any more
    }

    /** Sideways there is little height: the remote goes into one row, and away while somebody types. */
    private void arrange() {
        boolean wide = wide();
        ((LinearLayout) remote).setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        ((LinearLayout) remote).setGravity(wide ? Gravity.CENTER_VERTICAL : Gravity.NO_GRAVITY);
        LinearLayout.LayoutParams info = new LinearLayout.LayoutParams(wide ? 0 : ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, wide ? 1 : 0);
        LinearLayout.LayoutParams buttons = new LinearLayout.LayoutParams(wide ? 0 : ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, wide ? 1 : 0);
        int gap = Math.round(12 * getResources().getDisplayMetrics().density);
        if (wide) buttons.setMarginStart(gap);
        else buttons.topMargin = gap;
        findViewById(R.id.remote_info).setLayoutParams(info);
        findViewById(R.id.remote_buttons).setLayoutParams(buttons);
        panel.arrange(wide);
        remote.setPadding(remote.getPaddingLeft(), wide ? gap / 2 : remote.getPaddingLeft(), remote.getPaddingRight(), wide ? gap / 2 : remote.getPaddingLeft());
        showFound();
    }

    @Override
    public void onBackPressed() {
        if (whole != null) leaveWhole();
        else if (panel.visible()) panel.back();
        else if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    // The browser

    private void startBrowser() {
        web = new WebView(this);
        page.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        watch = new PageWatch(web) {
            @Override
            void onFound(Found.Item item) {
                if (item != null) said(item);
                runOnUiThread(MainActivity.this::showFound);
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                super.onPageStarted(view, url, icon);
                popup.setVisibility(View.GONE);
                notice.setVisibility(View.GONE);
                notLoaded.clear();
                Report.say("page " + Report.place(url));
                panel.pageStarted(url);
            }

            @Override
            void trouble(String what) {
                if (notLoaded.add(what)) Report.say(what);
            }

            @Override
            void notLoaded(String url) {
                runOnUiThread(() -> {
                    if (notLoaded.add(Urls.host(url)) && notLoaded.size() <= 8) Report.say("advertising not loaded: " + Urls.host(url));
                });
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (!request.isForMainFrame()) return;
                Report.say("page answers " + response.getStatusCode());
                Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                if (response.getResponseHeaders() != null) headers.putAll(response.getResponseHeaders());
                nothingThere = "0".equals(headers.get("Content-Length")) ? response.getStatusCode() : 0;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // The browser would show a text of its own, black on black.
                if (nothingThere != 0) showNotice(R.string.page_failed, R.string.nothing_there);
                nothingThere = 0;
                panel.pageFinished();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (!request.isForMainFrame()) return;
                int code = error.getErrorCode();
                Report.say("page failed: " + code);
                showNotice(R.string.page_failed, code == ERROR_HOST_LOOKUP ? R.string.no_host : code == ERROR_FAILED_SSL_HANDSHAKE ? R.string.bad_certificate : R.string.no_answer);
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.cancel();
                if (error.getUrl().equals(wanted) || error.getUrl().equals(view.getUrl())) showNotice(R.string.page_failed, R.string.bad_certificate);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                wanted(url);
                store.page(url);
                showMarks();
                panel.pageStarted(url);          // also when only the part after the # is another one
            }

            @Override
            void gone(boolean crashed) {
                String url = store.page();
                Report.say(crashed ? "page crashed" : "page closed by Android");
                leaveWhole();
                page.removeAllViews();
                web.destroy();
                startBrowser();
                showFound();
                if (behind != null) return;
                if (away) {
                    web.onPause();
                    later = url;
                    return;
                }
                // A page that does it again would do it for ever, and nobody could type another address.
                long now = SystemClock.elapsedRealtime();
                boolean own = crashed && !LinkCheck.maybeToBlame();
                boolean often = own && now - crashedAt < CRASH_MS;
                if (own) crashedAt = now;
                if (often) {
                    store.page(null);
                    showNotice(R.string.page_failed, R.string.page_crashed);
                } else {
                    open(url);
                }
            }
        };
        PageWatch.visible = watch;
        web.setWebChromeClient(new WebChromeClient() {
            /** Without this, WebView writes the page's messages to the system log, with addresses in them. */
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                return true;
            }

            @Override
            public void onProgressChanged(WebView view, int percent) {
                progress.setProgress(percent);
                progress.setVisibility(percent < 100 ? View.VISIBLE : View.INVISIBLE);
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                showFound();
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback over) {
                showWhole(view, over);
            }

            @Override
            public void onHideCustomView() {
                leaveWhole();
            }

            /** Every new window is blocked. A WebView that loads nothing only finds out where it wanted to go. */
            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean byTap, Message result) {
                WebView probe = new WebView(MainActivity.this);
                probe.getSettings().setBlockNetworkLoads(true);
                probe.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView probe, WebResourceRequest request) {
                        String url = request.getUrl().toString();
                        if (Urls.isWeb(url) && !Ads.is(url, web.getUrl())) page.postDelayed(() -> newWindow(url), TAP_KNOWN_MS);
                        else Report.say("window to advertising: " + Urls.host(url));
                        return true;
                    }

                    @Override
                    public boolean onRenderProcessGone(WebView probe, RenderProcessGoneDetail detail) {
                        return true;          // else the whole app goes with it
                    }
                });
                ((WebView.WebViewTransport) result.obj).setWebView(probe);
                result.sendToTarget();
                page.postDelayed(probe::destroy, PROBE_MS);
                return true;
            }
        });
    }

    private void wanted(String url) {
        wanted = url;
        if (!address.hasFocus()) address.setText(shortened(url));
    }

    private static String shortened(String url) {
        String rest = url.replaceFirst("(?i)^https?://(www\\.)?", "");
        return rest.endsWith("/") && rest.indexOf('/') == rest.length() - 1 ? rest.substring(0, rest.length() - 1) : rest;
    }

    private void open(String url) {
        open(url, null);
    }

    private void open(String url, String from) {
        if (url != null) wanted = url;
        address.clearFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(address.getWindowToken(), 0);
        if (url == null) return;
        behind = null;
        address.setText(address.hasFocus() ? url : shortened(url));          // before Android 9 it keeps the focus
        if (from == null) web.loadUrl(url);
        else web.loadUrl(url, Map.of("Referer", from));
    }

    /** What was typed counts when the page is not there. */
    private void reload() {
        if (notice.getVisibility() == View.VISIBLE || web.getUrl() == null) open(address.hasFocus() ? Typed.address(address.getText().toString()) : wanted);
        else web.reload();
    }

    /** Which panel is open, and whether this page is saved. */
    private void showMarks() {
        ImageButton list = findViewById(R.id.list), saved = findViewById(R.id.saved);
        list.setColorFilter(getColor(panel.showsStreams() ? R.color.accent_text : R.color.text));
        saved.setColorFilter(getColor(panel.showsSaved() ? R.color.accent_text : R.color.text));
        saved.setImageResource(store.saved().has(behind != null ? behind : web.getUrl()) ? R.drawable.ic_star_full : R.drawable.ic_star);
    }

    private void showMenu(View at) {
        String url = web.getUrl();
        PopupMenu menu = new PopupMenu(this, at, Gravity.END);
        if (Urls.isWeb(url)) menu.getMenu().add(0, 1, 0, Ads.allowedOn(url) ? R.string.block_ads : R.string.allow_ads);
        menu.getMenu().add(0, 5, 0, R.string.favourite_teams);
        if (transfer.hasSomething()) menu.getMenu().add(0, 3, 0, R.string.export_pages);
        menu.getMenu().add(0, 4, 0, R.string.import_pages);
        menu.getMenu().add(0, 2, 0, R.string.report);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) switchAds();
            else if (item.getItemId() == 3) transfer.export();
            else if (item.getItemId() == 4) transfer.open();
            else if (item.getItemId() == 5) new Words(this, store, panel::marksChanged).show();
            else showReport();
            return true;
        });
        menu.show();
    }

    private void showReport() {
        TextView text = new TextView(this, null, 0, R.style.Text_Quiet);
        int gap = Math.round(24 * getResources().getDisplayMetrics().density);
        text.setPadding(gap, gap / 2, gap, gap / 2);
        text.setTextIsSelectable(true);
        text.setTextSize(12);
        text.setText(Report.text());
        ScrollView all = new ScrollView(this);
        all.addView(text);
        all.setVerticalFadingEdgeEnabled(true);
        all.setFadingEdgeLength(gap);
        all.post(() -> all.fullScroll(View.FOCUS_DOWN));
        FrameLayout around = new FrameLayout(this);
        around.setPadding(0, gap / 2, 0, 0);
        around.addView(all);
        new AlertDialog.Builder(this).setTitle(R.string.report).setView(around).setNeutralButton(R.string.clear, (d, i) -> Report.clear()).setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.share, (d, i) -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Report.text()), null))).show();
    }

    /** Some pages do not work without their advertising. */
    private void switchAds() {
        String url = web.getUrl();
        if (!Urls.isWeb(url)) return;
        Set<String> sites = new HashSet<>(store.adsAllowed());
        boolean allow = !Ads.allowedOn(url);
        if (allow) sites.add(Urls.host(url));
        else sites.removeIf(site -> Urls.sameSite(site, Urls.host(url)));
        store.adsAllowed(sites);
        Ads.load(this);
        Toast.makeText(this, allow ? R.string.ads_allowed : R.string.ads_blocked, Toast.LENGTH_SHORT).show();
        if (!panel.reload()) reload();
    }

    private void showNotice(int text, int why) {
        boolean failed = why != 0;
        if (failed) panel.hide();
        noticeText.setText(text);
        if (failed) noticeWhy.setText(why);
        noticeWhy.setVisibility(failed ? View.VISIBLE : View.GONE);
        noticeReload.setVisibility(failed ? View.VISIBLE : View.GONE);
        findViewById(R.id.notice_icon).setVisibility(failed ? View.GONE : View.VISIBLE);
        notice.setVisibility(View.VISIBLE);
    }

    /** There are no tabs: a link that somebody tapped opens in place of the page. All other windows only when asked for. */
    private void newWindow(String url) {
        boolean tapped = watch.tapped(url);
        Report.say((tapped ? "link to a new tab: " : "window blocked: ") + Report.place(url));
        String page = web.getUrl();
        if (tapped && Urls.isWeb(page)) open(url, Urls.host(url).equals(Urls.host(page)) ? page : Urls.origin(page) + "/");
        else blocked(url);
    }

    private void said(Found.Item item) {
        String what = "found " + item.kind + " " + Report.stream(item.url);
        runOnUiThread(() -> {
            if (notLoaded.add(what) && notLoaded.size() < 60) Report.say(what);
        });
    }

    // A video on the whole screen

    private void showWhole(View view, WebChromeClient.CustomViewCallback over) {
        leaveWhole();
        whole = view;
        wholeOver = over;
        view.setBackgroundColor(Color.BLACK);
        ((ViewGroup) getWindow().getDecorView()).addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        bars(false);
        web.evaluateJavascript("(function(){var e=document.fullscreenElement,v=e&&(e.tagName==='VIDEO'?e:e.querySelector('video'));return !!v&&v.videoHeight>v.videoWidth})()", upright -> {
            if (whole == view && !"true".equals(upright)) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        });
    }

    private void leaveWhole() {
        if (whole == null) return;
        ((ViewGroup) getWindow().getDecorView()).removeView(whole);
        whole = null;
        WebChromeClient.CustomViewCallback over = wholeOver;
        wholeOver = null;
        bars(true);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        over.onCustomViewHidden();
    }

    @SuppressWarnings("deprecation")          // the new way starts with Android 11
    private void bars(boolean there) {
        getWindow().getDecorView().setSystemUiVisibility(there ? View.SYSTEM_UI_FLAG_VISIBLE : View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void blocked(String url) {
        popupUrl = url;
        popup.setVisibility(View.VISIBLE);
        popup.removeCallbacks(hidePopup);
        popup.postDelayed(hidePopup, POPUP_MS);
    }

    // What the page has asked for

    private void castFirst(boolean chooseTv) {
        List<Found.Item> all = watch.found.all();
        if (!all.isEmpty()) cast(watch.found, all.get(0), title(), web.getUrl(), null, chooseTv);
    }

    private void showFound() {
        List<Found.Item> all = watch.found.all();
        boolean crowded = CastService.session() != null && getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        foundPanel.setVisibility(all.isEmpty() || crowded || panel != null && panel.visible() ? View.GONE : View.VISIBLE);
        if (all.isEmpty()) return;
        foundName.setText(title());
        foundCount.setText(getString(R.string.found, all.size()));
        ((TextView) findViewById(R.id.cast)).setText(connector.connecting() ? R.string.connecting : R.string.play_on_tv);
    }

    private String title() {
        String title = web.getTitle();
        return title == null || title.isEmpty() || Urls.isWeb(title) ? Urls.host(String.valueOf(web.getUrl())) : title;
    }

    private void chooseStream() {
        Found from = watch.found;
        List<Found.Item> all = from.all();
        CharSequence[] names = new CharSequence[all.size()];
        for (int i = 0; i < names.length; i++) {
            Found.Item item = all.get(i);
            String path = Urls.path(item.url);
            names[i] = item.kind + "  ·  " + Urls.host(item.url) + "\n" + path.substring(path.lastIndexOf('/') + 1);
        }
        new AlertDialog.Builder(this).setTitle(R.string.streams).setItems(names, (d, i) -> cast(from, all.get(i), title(), web.getUrl(), null, false)).show();
    }

    /** @param among what the page had asked for when it was chosen: until there is a TV, another page may be open */
    private void cast(Found among, Found.Item item, String title, String page, String from, boolean chooseTv) {
        if (!chooseTv && foundPanel.getVisibility() != View.VISIBLE) Toast.makeText(this, R.string.connecting, Toast.LENGTH_SHORT).show();
        connector.connect(chooseTv, tv -> {
            askToNotify();
            Stream stream = among.stream(item, UUID.randomUUID().toString(), title);
            watch.pauseMedia();
            Report.say("play " + stream.kind + " " + Report.stream(stream.url) + " from " + Report.place(page));
            CastService.play(this, tv, stream, item.at, page, from, among == watch.found ? watch.places : List.of());
        });
    }

    private void askToNotify() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 0);
    }

    // The remote

    private void showRemote() {
        Session session = CastService.session();
        remote.setVisibility(session == null || typing && wide() ? View.GONE : View.VISIBLE);
        if ((session != null) != casting) {
            casting = session != null;
            showFound();
            if (session == null && !away) connector.resume();          // something may still be on: what was there before, or one that could not be stopped
        }
        boolean busy = session != null && !session.field("state").equals("error");
        panel.onTv(busy ? session.page() : null);
        options.changed();
        findViewById(R.id.cast).setBackgroundResource(busy ? R.drawable.button_quiet : R.drawable.button_accent);
        if (session == null) return;
        session.watched = true;
        remoteTitle.setText(session.title());
        boolean closed = session.away();
        remotePause.setText(closed ? R.string.play_on_tv : session.field("state").equals("paused") ? R.string.resume : R.string.pause);
        remoteOptions.setVisibility(session.choices().isEmpty() ? View.GONE : View.VISIBLE);
        boolean live = session.state != null && session.state.optBoolean("live");
        long duration = session.state == null ? -1 : session.state.optLong("durationMs", -1);
        // Of a stream that has failed there is nothing to do but to put it away.
        remotePause.setVisibility(busy ? View.VISIBLE : View.GONE);
        remoteStop.setText(busy ? R.string.stop : R.string.close);
        remoteLive.setVisibility(live && busy && !closed ? View.VISIBLE : View.GONE);
        remoteSeek.setVisibility(!live && duration > 0 && busy && !closed ? View.VISIBLE : View.GONE);
        if (seeking) return;
        String words = CastService.words(this, session);
        boolean bad = session.lost || session.field("state").equals("error");
        remoteStatus.setTextColor(getColor(bad ? R.color.error_text : closed ? R.color.text_quiet : R.color.accent_text));
        if (!live && duration > 0) {
            long position = session.state.optLong("positionMs");
            remoteSeek.setMax((int) duration);
            remoteSeek.setProgress((int) position);
            if (!bad && !closed) words += "  ·  " + CastService.clock(position) + " / " + CastService.clock(duration);
        }
        remoteStatus.setText(words);
    }
}
