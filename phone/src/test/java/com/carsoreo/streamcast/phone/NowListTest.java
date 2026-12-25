package com.carsoreo.streamcast.phone;

import android.app.AlertDialog;
import android.content.Context;
import android.database.DataSetObserver;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.ServiceWorkerClient;
import android.webkit.ServiceWorkerController;
import android.webkit.ServiceWorkerWebSettings;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import com.carsoreo.streamcast.link.Marks;
import com.carsoreo.streamcast.link.OnNow;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvLink;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowNetwork;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/** The list on the screen. On mobile data, so nothing is loaded. With -Dshots=folder it draws what it shows. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w411dp-h891dp-xhdpi", shadows = NowListTest.NoServiceWorkers.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class NowListTest {

    @Implements(ServiceWorkerController.class)
    public static class NoServiceWorkers {
        @Implementation
        protected static ServiceWorkerController getInstance() {
            return new ServiceWorkerController() {
                @Override
                public ServiceWorkerWebSettings getServiceWorkerWebSettings() {
                    return null;
                }

                @Override
                public void setServiceWorkerClient(ServiceWorkerClient client) {
                }
            };
        }
    }

    private static final String A = "https://a.example/", B = "https://b.example/", C = "https://c.example/";

    private ActivityController<MainActivity> controller;
    private MainActivity activity;

    /** As 1.1 has written it. */
    @Before
    public void saved() {
        RuntimeEnvironment.getApplication().getSharedPreferences("phone", Context.MODE_PRIVATE).edit()
                .putString("saved", "[{\"url\":\"" + A + "\",\"name\":\"Sports today\",\"worked\":[\"" + A + "1\"]},{\"url\":\"" + B + "\",\"name\":\"Second page\",\"worked\":[]},{\"url\":\"" + C + "\",\"name\":\"Films\"}]")
                .putString("page", A).commit();
        OnNow now = new Store(RuntimeEnvironment.getApplication()).onNow();
        for (OnNow.Way way : now.ways()) now.gone(way.url);
        for (String page : new String[]{A, B, C}) now.soon(page, List.of());
        for (String word : now.marks.words()) now.marks.remove(word);
        for (Marks.Hidden one : now.marks.hidden(0)) now.marks.show(one);
        long at = System.currentTimeMillis();
        way(now, A, "Northtown - Southport", "Football", 720, at);
        way(now, B, "Southport vs Northtown", "", 1080, at - 180_000);
        way(now, B, "Eastfield vs Westbrook", "LIVE FOOTBALL", 0, at - 60_000);
        way(now, A, "Lake Bears - River Wolves", "Ice Hockey", 720, at - 8_000_000);
        way(now, A, "Channel 5", "", 360, at);
        way(now, C, "The Long Clip", "Films", 1080, at - 240_000);
    }

    private static void way(OnNow now, String page, String name, String topic, int height, long seen) {
        now.plays(new OnNow.Way(page + name.hashCode(), page, name, topic, !topic.equals("Films"), height, 0, seen, Set.of(page)));
    }

    private void start() {
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        activity = controller.get();
        settle();
    }

    private static void settle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
    }

    private List<String> lines() {
        ListView list = activity.findViewById(R.id.now_list);
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < list.getAdapter().getCount(); i++) {
            View row = list.getAdapter().getView(i, null, list);
            TextView below = row.findViewById(R.id.row_below);
            lines.add(row instanceof TextView ? "[" + ((TextView) row).getText() + "]" : ((TextView) row.findViewById(R.id.row_name)).getText() + " | " + below.getText());
        }
        return lines;
    }

    private void draw(String name) throws IOException {
        String folder = System.getProperty("shots");
        if (folder == null) return;
        settle();
        View all = activity.getWindow().getDecorView();
        Bitmap picture = Bitmap.createBitmap(all.getWidth(), all.getHeight(), Bitmap.Config.ARGB_8888);
        all.draw(new Canvas(picture));
        try (FileOutputStream out = new FileOutputStream(new File(folder, name + ".png"))) {
            picture.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    @Test
    public void whatIsKnownIsThereAtOnce() throws IOException {
        start();
        assertEquals(View.VISIBLE, activity.findViewById(R.id.now_list).getVisibility());
        assertEquals("[[Films], The Long Clip | Video  ·  1080p  ·  4\u00a0min  ·  Films, [Football], Eastfield vs Westbrook | Live  ·  1\u00a0min  ·  Second page, "
                + "Northtown - Southport | Live  ·  1080p  ·  now  ·  Sports today, Second page, [Ice Hockey], Lake Bears - River Wolves | Live  ·  720p  ·  2\u00a0h  ·  Sports today, "
                + "[Channels], Channel 5 | Live  ·  360p  ·  now  ·  Sports today]", lines().toString());
        assertEquals("5 streams", ((TextView) activity.findViewById(R.id.now_status)).getText().toString());
        draw("portrait");
        activity.findViewById(R.id.now_page).performClick();
        assertEquals("[Sports today]", lines().get(0));
        assertTrue(lines().toString(), lines().contains("Northtown - Southport | Live  ·  Football  ·  1080p  ·  now  ·  +1"));
        draw("by-page");
        activity.findViewById(R.id.now_topic).performClick();
        activity.findViewById(R.id.now_find).performClick();
        ((EditText) activity.findViewById(R.id.now_search)).setText("south");
        assertEquals("the word, a heading and what is found", 3, lines().size());
        draw("search");
        activity.onBackPressed();
        assertEquals("only the search is over", 9, lines().size());
        activity.findViewById(R.id.tab_saved).performClick();
        assertEquals(3, ((ListView) activity.findViewById(R.id.panel_list)).getAdapter().getCount());
        draw("saved");
        activity.findViewById(R.id.tab_now).performClick();
        assertEquals(9, lines().size());
        activity.onBackPressed();
        assertEquals(View.GONE, activity.findViewById(R.id.panel).getVisibility());
    }

    private ListView list() {
        return activity.findViewById(R.id.now_list);
    }

    private int line(String begins) {
        List<String> lines = lines();
        for (int i = 0; i < lines.size(); i++) if (lines.get(i).startsWith(begins)) return i;
        throw new AssertionError(begins + " is not in " + lines);
    }

    private void tap(String line) {
        list().getOnItemClickListener().onItemClick(list(), null, line(line), 0);
        settle();
    }

    /** Holds a line and chooses from what is offered. */
    private void hold(String line, String... choices) {
        list().getOnItemLongClickListener().onItemLongClick(list(), null, line(line), 0);
        choose(choices);
    }

    private void choose(String... choices) {
        for (String choice : choices) {
            ShadowAlertDialog dialog = shadowOf((AlertDialog) ShadowAlertDialog.getLatestDialog());
            List<String> items = new ArrayList<>();
            for (CharSequence item : dialog.getItems()) items.add(item.toString());
            assertTrue(choice + " is not in " + items, items.contains(choice));
            dialog.clickOnItem(items.indexOf(choice));
            settle();
        }
    }

    @Test
    public void hiddenAndBack() throws IOException {
        start();
        hold("Channel 5", "Hide for good");
        hold("Northtown - Southport", "Hide today");
        assertEquals("3 streams", ((TextView) activity.findViewById(R.id.now_status)).getText().toString());
        assertEquals("2 hidden | ", lines().get(lines().size() - 1));
        tap("2 hidden");
        assertEquals(List.of("Northtown - Southport | Hidden today", "Channel 5 | Hidden for good"), lines().subList(lines().size() - 2, lines().size()));
        draw("hidden");
        tap("Northtown - Southport");
        assertTrue(lines().get(line("Northtown - Southport")).contains("Live"));
        assertEquals("Channel 5 | Hidden for good", lines().get(lines().size() - 1));
        activity.findViewById(R.id.tab_saved).performClick();
        ListView saved = activity.findViewById(R.id.panel_list);
        saved.getOnItemLongClickListener().onItemLongClick(saved, null, 2, 0);
        choose("Hide from On now today");
        assertEquals("c.example  ·  Not in On now today", ((TextView) saved.getAdapter().getView(2, null, saved).findViewById(R.id.row_below)).getText().toString());
        draw("saved-hidden");
        activity.findViewById(R.id.tab_now).performClick();
        assertFalse(lines().toString(), lines().contains("[Films]"));
        activity.findViewById(R.id.tab_saved).performClick();
        saved.getOnItemLongClickListener().onItemLongClick(saved, null, 2, 0);
        choose("Show in On now");
        assertEquals("c.example", ((TextView) saved.getAdapter().getView(2, null, saved).findViewById(R.id.row_below)).getText().toString());
    }

    @Test
    public void aTeamOnTop() throws IOException {
        start();
        hold("Northtown - Southport", "Add to favorites", "Southport");
        assertEquals("[Favorites]", lines().get(0));
        assertTrue(lines().get(1).startsWith("Northtown - Southport"));
        assertEquals(List.of("Southport"), new Store(activity).onNow().marks.words());
        hold("Northtown - Southport", "Remove “Southport” from favorites");
        assertEquals("[Films]", lines().get(0));
        activity.findViewById(R.id.now_find).performClick();
        ((EditText) activity.findViewById(R.id.now_search)).setText("wolves ");
        settle();
        tap("Add “wolves” to favorites");
        assertEquals("[Remove “wolves” from favorites | , [Favorites], Lake Bears - River Wolves | Live  ·  Ice Hockey  ·  720p  ·  2\u00a0h  ·  Sports today]", lines().toString());
        draw("word");
        activity.onBackPressed();
        assertEquals("[Favorites]", lines().get(0));
        new Words(activity, new Store(activity), () -> { }).show();
        AlertDialog dialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
        ((EditText) dialog.findViewById(R.id.words_field)).setText("Eastfield");
        dialog.findViewById(R.id.words_add).performClick();
        assertEquals(2, ((ViewGroup) dialog.findViewById(R.id.words_list)).getChildCount());
        dialog.findViewById(R.id.word_remove).performClick();
        assertEquals(List.of("wolves"), new Store(activity).onNow().marks.words());
    }

    @Test
    public void soon() throws IOException {
        long now = System.currentTimeMillis();
        OnNow onNow = new Store(RuntimeEnvironment.getApplication()).onNow();
        onNow.soon(A, List.of(new OnNow.Way(A + "s1", A, "Hill Foxes vs Bay Gulls", "Basketball", true, 0, 0, now, Set.of(A)).starting(now + 40 * 60_000),
                new OnNow.Way(A + "s2", A, "Upperham - Lowerby", "Football", true, 0, 0, now, Set.of(A)).starting(now + 5 * 3_600_000)));
        start();
        assertEquals(lines().toString(), "[Soon]", lines().get(9));
        assertEquals("Hill Foxes vs Bay Gulls | Starts in 40\u00a0min  ·  Basketball  ·  Sports today", lines().get(10));
        assertTrue(lines().get(11), lines().get(11).matches("Upperham - Lowerby \\| Starts \\d.*  ·  Football  ·  Sports today"));
        assertEquals("they do not play yet", "5 streams", ((TextView) activity.findViewById(R.id.now_status)).getText().toString());
        list().setSelection(9);
        draw("soon");
        tap("Hill Foxes");
        assertEquals("a tap opens the page", View.GONE, activity.findViewById(R.id.panel).getVisibility());
    }

    private int paused() {
        return activity.findViewById(R.id.now_paused).getVisibility();
    }

    @Test
    public void whatWasAllowedOnMobileDataIsNotAllowedForEver() {
        start();
        assertEquals(View.VISIBLE, paused());
        activity.findViewById(R.id.now_anyway).performClick();
        assertEquals(View.GONE, paused());
        controller.pause().stop();
        controller.restart().start().resume();
        settle();
        assertEquals("the same network", View.GONE, paused());
        controller.pause().stop();
        // Home and out again while nobody looks: that is another mobile network.
        ConnectivityManager network = activity.getSystemService(ConnectivityManager.class);
        Map<Integer, Network> networks = ReflectionHelpers.getField(shadowOf(network), "netIdToNetwork");
        networks.put(ConnectivityManager.TYPE_MOBILE, ShadowNetwork.newInstance(77));
        assertTrue(network.isActiveNetworkMetered());
        controller.restart().start().resume();
        settle();
        assertEquals(View.VISIBLE, paused());
        controller.pause().stop();
    }

    @Test
    public void theRemoteDoesNotDrawTheListEverySecond() {
        start();
        int[] drawn = {0};
        ((ListView) activity.findViewById(R.id.now_list)).getAdapter().registerDataSetObserver(new DataSetObserver() {
            @Override
            public void onChanged() {
                drawn[0]++;
            }
        });
        Panel panel = ReflectionHelpers.getField(activity, "panel");
        for (int i = 0; i < 5; i++) panel.onTv(A + "1");
        assertEquals(1, drawn[0]);
        panel.onTv(null);
        assertEquals(2, drawn[0]);
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    public void sideways() throws IOException {
        start();
        draw("landscape");
        View search = activity.findViewById(R.id.now_search), bar = activity.findViewById(R.id.now_bar), tabs = activity.findViewById(R.id.tabs);
        activity.findViewById(R.id.now_find).performClick();
        assertEquals("one row: above the keyboard there is no room for more", tabs, search.getParent());
        assertEquals(View.VISIBLE, search.getVisibility());
        assertEquals(View.GONE, bar.getVisibility());
        assertTrue(search.hasFocus());
        draw("landscape-search");
        RuntimeEnvironment.setQualifiers("+port");
        activity.onConfigurationChanged(activity.getResources().getConfiguration());
        assertEquals(activity.findViewById(R.id.panel), search.getParent());
        assertEquals(View.VISIBLE, bar.getVisibility());
        assertTrue(search.hasFocus());
        activity.onBackPressed();
        assertEquals(View.GONE, search.getVisibility());
        assertEquals(View.VISIBLE, bar.getVisibility());
    }

    private void keyboard(int height) {
        activity.getWindow().getDecorView().dispatchApplyWindowInsets(new WindowInsets.Builder().setSystemWindowInsets(Insets.of(0, 0, 0, height)).build());
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    public void sidewaysTheRemoteMakesRoomForTheKeyboard() throws Exception {
        start();
        ServerSocket silent = new ServerSocket(0, 0, InetAddress.getLoopbackAddress());          // a TV that does not answer yet
        TvLink tv = new TvLink("127.0.0.1:" + silent.getLocalPort(), "token");
        Stream stream = Stream.parse(new JSONObject("{\"id\": \"1\", \"url\": \"https://cdn.example/a.m3u8\", \"kind\": \"HLS\", \"title\": \"Channel 5\", \"headers\": {}, \"hosts\": {}}"));
        CastService.play(activity, tv, stream, 0, A, null, List.of());
        ServiceController<CastService> service = Robolectric.buildService(CastService.class, shadowOf(activity.getApplication()).getNextStartedService()).create().startCommand(0, 1);
        settle();
        View remote = activity.findViewById(R.id.remote);
        assertEquals(View.VISIBLE, remote.getVisibility());
        keyboard(400);
        assertEquals(View.GONE, remote.getVisibility());
        keyboard(0);
        assertEquals(View.VISIBLE, remote.getVisibility());
        service.destroy();
        silent.close();
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi", fontScale = 1.8f)
    public void largeText() throws IOException {
        start();
        draw("large");
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi", fontScale = 2f)
    public void inTheRemoteAWordKeepsItsEnd() {
        start();
        activity.findViewById(R.id.remote).setVisibility(View.VISIBLE);
        settle();
        for (int id : new int[]{R.id.remote_pause, R.id.remote_live, R.id.remote_stop}) {
            TextView button = activity.findViewById(id);
            assertEquals(button.getText().length(), button.getLayout().getLineEnd(0));
            assertTrue(button.getLayout().getLineWidth(0) <= button.getWidth() - button.getPaddingLeft() - button.getPaddingRight());
        }
    }
}
