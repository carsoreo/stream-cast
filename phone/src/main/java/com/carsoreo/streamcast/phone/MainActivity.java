package com.carsoreo.streamcast.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.Typed;
import com.carsoreo.streamcast.link.Urls;

import java.util.List;
import java.util.UUID;

/** The browser, and the remote while something is on the TV. */
public final class MainActivity extends Activity {

    private static final int POPUP_MS = 6_000;
    private static final int PROBE_MS = 5_000;

    private Store store;
    private Connector connector;
    private WebView web;
    private PageWatch watch;
    private FrameLayout page;
    private EditText address;
    private ProgressBar progress;
    private View popup, foundPanel, remote;
    private TextView foundName, foundCount, remoteTitle, remoteStatus, remotePause, remoteLive;
    private SeekBar remoteSeek;
    private String popupUrl;
    private boolean seeking;
    private final Runnable hidePopup = () -> popup.setVisibility(View.GONE);

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_main);
        store = new Store(this);
        connector = new Connector(this, store);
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

        findViewById(R.id.back).setOnClickListener(v -> onBackPressed());
        findViewById(R.id.reload).setOnClickListener(v -> web.reload());
        address.setOnEditorActionListener((v, action, event) -> {
            open(Typed.address(address.getText().toString()));
            return true;
        });
        findViewById(R.id.popup_open).setOnClickListener(v -> {
            popup.setVisibility(View.GONE);
            open(popupUrl);
        });
        findViewById(R.id.found_list).setOnClickListener(v -> chooseStream());
        findViewById(R.id.cast).setOnClickListener(v -> cast(first(), false));
        findViewById(R.id.cast).setOnLongClickListener(v -> {
            cast(first(), true);
            return true;
        });
        remotePause.setOnClickListener(v -> {
            Session session = CastService.session();
            if (session != null) session.command(session.field("state").equals("paused") ? "resume" : "pause", 0);
        });
        remoteLive.setOnClickListener(v -> {
            if (CastService.session() != null) CastService.session().command("live", 0);
        });
        findViewById(R.id.remote_stop).setOnClickListener(v -> {
            if (CastService.session() != null) CastService.session().stop();
        });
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

        PageWatch.watchServiceWorkers();
        startBrowser();
        if (!openShared(getIntent())) open(store.page());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openShared(intent);
    }

    private boolean openShared(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return false;
        String url = Typed.address(intent.getStringExtra(Intent.EXTRA_TEXT));
        open(url);
        return url != null;
    }

    @Override
    protected void onStart() {
        super.onStart();
        CastService.watch(this::showRemote);
        showRemote();
    }

    @Override
    protected void onStop() {
        super.onStop();
        CastService.watch(null);
        if (CastService.session() != null) CastService.session().watched = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        connector.close();
        web.destroy();
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    // The browser

    private void startBrowser() {
        web = new WebView(this);
        page.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        watch = new PageWatch(web) {
            @Override
            void onFound(Found.Item item) {
                runOnUiThread(MainActivity.this::showFound);
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                super.onPageStarted(view, url, icon);
                popup.setVisibility(View.GONE);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                if (!address.hasFocus()) address.setText(url);
                store.page(url);
            }

            @Override
            void gone() {
                String url = store.page();
                page.removeAllViews();
                web.destroy();
                startBrowser();
                open(url);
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

            /** Every new window is blocked. A WebView that loads nothing only finds out where it wanted to go. */
            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean byTap, Message result) {
                WebView probe = new WebView(MainActivity.this);
                probe.getSettings().setBlockNetworkLoads(true);
                probe.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView probe, WebResourceRequest request) {
                        String url = request.getUrl().toString();
                        if (Urls.isWeb(url)) blocked(url);
                        return true;
                    }
                });
                ((WebView.WebViewTransport) result.obj).setWebView(probe);
                result.sendToTarget();
                page.postDelayed(probe::destroy, PROBE_MS);
                return true;
            }
        });
    }

    private void open(String url) {
        address.clearFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(address.getWindowToken(), 0);
        if (url == null) return;
        address.setText(url);
        web.loadUrl(url);
    }

    private void blocked(String url) {
        popupUrl = url;
        popup.setVisibility(View.VISIBLE);
        popup.removeCallbacks(hidePopup);
        popup.postDelayed(hidePopup, POPUP_MS);
    }

    // What the page has asked for

    private Found.Item first() {
        List<Found.Item> all = watch.found.all();
        return all.isEmpty() ? null : all.get(0);
    }

    private void showFound() {
        List<Found.Item> all = watch.found.all();
        foundPanel.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        if (all.isEmpty()) return;
        foundName.setText(title());
        foundCount.setText(getString(R.string.found, all.size()));
    }

    private String title() {
        String title = web.getTitle();
        return title == null || title.isEmpty() || Urls.isWeb(title) ? Urls.host(String.valueOf(web.getUrl())) : title;
    }

    private void chooseStream() {
        List<Found.Item> all = watch.found.all();
        CharSequence[] names = new CharSequence[all.size()];
        for (int i = 0; i < names.length; i++) {
            Found.Item item = all.get(i);
            String path = Urls.path(item.url);
            names[i] = item.kind + "  ·  " + Urls.host(item.url) + "\n" + path.substring(path.lastIndexOf('/') + 1);
        }
        new AlertDialog.Builder(this).setTitle(R.string.streams).setItems(names, (d, i) -> cast(all.get(i), false)).show();
    }

    private void cast(Found.Item item, boolean chooseTv) {
        if (item == null) return;
        String from = web.getUrl();
        String title = title();
        connector.connect(chooseTv, tv -> {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 0);
            }
            Stream stream = watch.found.stream(item, UUID.randomUUID().toString(), title);
            watch.pauseMedia();
            CastService.play(this, tv, stream, item.at, from);
        });
    }

    // The remote

    private void showRemote() {
        Session session = CastService.session();
        remote.setVisibility(session == null ? View.GONE : View.VISIBLE);
        boolean busy = session != null && !session.field("state").equals("error");
        findViewById(R.id.cast).setBackgroundResource(busy ? R.drawable.button_quiet : R.drawable.button_accent);
        if (session == null) return;
        session.watched = true;
        remoteTitle.setText(session.title());
        remotePause.setText(session.field("state").equals("paused") ? R.string.resume : R.string.pause);
        boolean live = session.state != null && session.state.optBoolean("live");
        long duration = session.state == null ? -1 : session.state.optLong("durationMs", -1);
        remoteLive.setVisibility(live ? View.VISIBLE : View.GONE);
        remoteSeek.setVisibility(!live && duration > 0 ? View.VISIBLE : View.GONE);
        if (seeking) return;
        String words = CastService.words(this, session);
        if (!live && duration > 0) {
            long position = session.state.optLong("positionMs");
            remoteSeek.setMax((int) duration);
            remoteSeek.setProgress((int) position);
            if (!session.field("state").equals("error")) words += "  ·  " + CastService.clock(position) + " / " + CastService.clock(duration);
        }
        remoteStatus.setText(words);
    }
}
