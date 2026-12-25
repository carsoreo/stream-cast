package com.carsoreo.streamcast.phone;

import android.app.Application;
import android.app.Notification;
import android.content.Intent;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.OnNow;
import com.carsoreo.streamcast.link.TvLink;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/** Something that several pages have, from the tap to the TV and to Stop. No TV answers here. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CastServiceTest implements Tries.Memory {

    private static final String A = "https://a.example/1", B = "https://b.example/1";

    private final Application app = RuntimeEnvironment.getApplication();
    private final Map<String, LinkCheck.Done> open = new LinkedHashMap<>();
    private ServiceController<CastService> service;

    @After
    public void close() {
        CastService.stop();
        if (service != null) service.destroy();
        assertNull(CastService.session());
    }

    @Override
    public Tries.Known stream(OnNow.Way way, String id, String title) {
        return null;
    }

    @Override
    public void tried(OnNow.Way way, boolean worked) {
    }

    @Override
    public void gone(OnNow.Way way) {
    }

    private void tap(String title, String... urls) {
        List<OnNow.Way> ways = new ArrayList<>();
        for (String url : urls) ways.add(new OnNow.Way(url, "https://hub.example/", title, "", true, 0, 0, 0, Set.of("https://hub.example/")));
        CastService.play(app, new TvLink("127.0.0.1:1", "token"), new Tries(title, ways, (url, from, then) -> {
            open.put(url, then);
            return () -> open.remove(url);
        }, this));
    }

    /** What Android does with the app's wish. */
    private void begins() {
        Intent wish = shadowOf(app).getNextStartedService();
        assertNotNull(wish);
        service = Robolectric.buildService(CastService.class, wish).create().startCommand(0, 1);
    }

    private void found(String url) {
        Found found = new Found("app");
        open.remove(url).done(found, found.request(url + ".m3u8", Map.of(), null, 0), false, null);
    }

    private String shown() {
        Notification now = shadowOf(service.get()).getLastForegroundNotification();
        return now.extras.getString(Notification.EXTRA_TITLE) + ", " + now.extras.getString(Notification.EXTRA_TEXT) + ", " + now.actions[0].title;
    }

    @Test
    public void theServiceIsThereBeforeTheStreamIs() {
        tap("North vs South", A, B);
        begins();
        assertEquals("North vs South, Checking…, Stop", shown());
        open.remove(A).done(null, null, false, null);
        found(B);
        assertNotNull("without another start, which Android does not allow from behind another app", CastService.session());
        assertNull(shadowOf(app).getNextStartedService());
        assertEquals(B, CastService.session().page());
    }

    @Test
    public void whenNoPageHasAStreamItLeaves() {
        tap("North vs South", A);
        begins();
        open.remove(A).done(null, null, false, null);
        assertTrue(shadowOf(service.get()).isStoppedBySelf());
        assertNull(CastService.session());
    }

    @Test
    public void stopBeforeTheFirstStream() {
        tap("North vs South", A, B);
        begins();
        LinkCheck.Done late = open.get(A);
        service.withIntent(new Intent(app, CastService.class).setAction("stop")).startCommand(0, 2);
        assertEquals("no page stays open", 0, open.size());
        assertTrue(shadowOf(service.get()).isStoppedBySelf());
        late.done(null, null, false, null);
        assertEquals(0, open.size());
    }

    @Test
    public void afterStopNoOtherPageGetsItsTurn() throws Exception {
        tap("North vs South", A, B);
        begins();
        found(A);
        CastService.session().state = new JSONObject("{\"state\": \"error\"}");
        service.get().changed();
        assertEquals("the next one", Set.of(B), open.keySet());
        CastService.stop();
        assertEquals("the TV may take a while to answer", 0, open.size());
        assertEquals(Set.of(), CastService.looking());
    }
}
