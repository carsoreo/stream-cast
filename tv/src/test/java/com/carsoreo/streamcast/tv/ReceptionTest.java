package com.carsoreo.streamcast.tv;

import android.app.Application;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;

import com.carsoreo.streamcast.link.Media;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvLink;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSettings;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/** What brings the app to the screen, and what does not. The phone is a real one, over a real connection. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ReceptionTest implements Reception.Screen {

    private final Application app = RuntimeEnvironment.getApplication();
    private final List<String> calls = new ArrayList<>();
    private Reception reception;
    private String address;
    private String code;
    private TvLink phone;

    @Before
    public void paired() throws Exception {
        shadowOf(app).setSystemService(Context.NSD_SERVICE, null);          // there is none on a desktop
        ShadowSettings.setCanDrawOverlays(true);
        new Store(app).opens(true);
        reception = new Reception(app);
        assertNull(reception.enter(this));
        // The port is the usual one, or another when something on this computer has that one.
        address = "127.0.0.1:" + reception.port();
        TvLink stranger = new TvLink(address, null);
        stranger.startPairing();
        idle();
        phone = new TvLink(address, stranger.pair(code));
        idle();
        assertNull("the code is gone", code);
        while (shadowOf(app).getNextStartedService() != null) { }          // on the screen it looks for the service
    }

    @After
    public void close() {
        reception.leave(this, null);
        reception.wait(false);
    }

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static Stream stream(String id, String link) {
        return new Stream(id, "https://cdn.example/" + link, Media.Kind.HLS, "Title", Map.of(), Map.of());
    }

    private Intent opened() {
        idle();
        return shadowOf(app).getNextStartedActivity();
    }

    private JSONObject now() {
        return reception.state.after(0, 0);
    }

    private void left(Reception.Kept kept) {
        reception.wait(true);
        reception.leave(this, kept);
    }

    @Test
    public void onlyPlayOpensTheApp() throws Exception {
        left(null);
        TvLink stranger = new TvLink(address, null), guess = new TvLink(address, "guess");
        stranger.hello();
        phone.hello();
        phone.state(0, 0);
        assertThrows(TvLink.Refused.class, stranger::startPairing);
        assertThrows(TvLink.Refused.class, () -> stranger.pair("0000"));
        assertThrows(TvLink.Refused.class, () -> stranger.play(stream("1", "a"), false, false));
        assertThrows(TvLink.Refused.class, () -> guess.play(stream("1", "a"), false, false));
        assertThrows("a new link for what is not there", TvLink.Refused.class, () -> phone.play(stream("1", "a"), true, false));
        for (String what : new String[]{"pause", "resume", "live", "seek", "nolink"}) assertThrows(TvLink.Refused.class, () -> phone.command(what, 0));
        phone.command("stop", 0);
        assertThrows(TvLink.Refused.class, () -> phone.choose("audio", "en"));
        assertNull(opened());

        phone.play(stream("1", "a"), false, false);
        Intent intent = opened();
        assertEquals(MainActivity.class.getName(), intent.getComponent().getClassName());
        assertNull("the stream is nobody else's business", intent.getExtras());
        assertEquals("loading", now().getString("state"));
        Reception.Kept kept = reception.enter(this);
        assertEquals("1", kept.stream.id);
        assertFalse(kept.paused);
        assertEquals("it was for the screen, not for this one", List.of(), calls);
    }

    @Test
    public void onTheScreenNothingIsOpened() throws Exception {
        reception.wait(true);
        phone.play(stream("1", "a"), false, false);
        assertNull(opened());
        assertEquals(List.of("play 1 false"), calls);
    }

    @Test
    public void withoutTheServiceTheTvIsGone() {
        reception.leave(this, null);
        assertThrows(IOException.class, () -> phone.hello());
        assertNull(opened());
    }

    @Test
    public void thePermissionWasTakenAway() throws Exception {
        left(null);
        ShadowSettings.setCanDrawOverlays(false);
        assertEquals("closed", assertThrows(TvLink.Refused.class, () -> phone.play(stream("1", "a"), false, false)).why);
        assertNull(opened());
        assertFalse(WaitService.on(app));
    }

    @Test
    public void androidDoesNotLetItOpen() throws Exception {
        left(null);
        phone.play(stream("1", "a"), false, false);
        assertNotNull(opened());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Reception.OPEN_MS));
        assertEquals("Open Stream Cast on the TV", now().getString("error"));
        assertNull("too late", reception.enter(this));
        assertEquals("idle", now().getString("state"));
    }

    @Test
    public void whatWasLeftGoesOnWhereItWas() throws Exception {
        reception.state.opened(stream("1", "a"), false);
        TrackChoices choices = new TrackChoices();
        left(new Reception.Kept(stream("1", "a"), false, 90_000, true, choices));
        assertTrue(now().getBoolean("away"));
        assertEquals(90_000, now().getLong("positionMs"));

        phone.play(stream("1", "b"), true, true);          // a new link meanwhile
        assertNull("is for later", opened());
        assertTrue(now().getBoolean("away") && now().getBoolean("relayed"));

        phone.play(stream("1", "c"), false, false);
        assertNotNull(opened());
        Reception.Kept kept = reception.enter(this);
        assertEquals("https://cdn.example/c", kept.stream.url);
        assertEquals(90_000, kept.place);
        assertTrue(!kept.paused && kept.choices == choices);
    }

    @Test
    public void stoppedWhileItWasLeft() throws Exception {
        reception.state.opened(stream("1", "a"), false);
        left(new Reception.Kept(stream("1", "a"), false, 0, true, new TrackChoices()));
        phone.command("stop", 0);
        idle();
        assertEquals("idle", now().getString("state"));
        assertNull(reception.enter(this));
    }

    @Test
    public void nothingWaitsForEver() {
        reception.state.opened(stream("1", "a"), false);
        left(new Reception.Kept(stream("1", "a"), false, 0, true, new TrackChoices()));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Reception.KEEP_MS + 1));
        assertEquals("", now().optString("id", "?"));
        assertNull(reception.enter(this));
    }

    @Test
    public void aRestartOnlyStartsTheService() {
        for (String what : new String[]{Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED}) {
            new StartReceiver().onReceive(app, new Intent(what));
            assertEquals(WaitService.class.getName(), shadowOf(app).getNextStartedService().getComponent().getClassName());
        }
        new StartReceiver().onReceive(app, new Intent("something.else"));
        assertNull(shadowOf(app).getNextStartedService());
        new Store(app).opens(false);
        new StartReceiver().onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));
        assertNull("not switched on", shadowOf(app).getNextStartedService());
        assertNull(opened());
    }

    @Test
    public void thePermissionComesWhileTheAppIsOpen() {
        ShadowSettings.setCanDrawOverlays(false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
        assertNull(shadowOf(app).getNextStartedService());
        ShadowSettings.setCanDrawOverlays(true);          // with adb: the app hears nothing of it
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
        assertEquals(WaitService.class.getName(), shadowOf(app).getNextStartedService().getComponent().getClassName());
        reception.wait(true);
        while (shadowOf(app).getNextStartedService() != null) { }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
        assertNull("it is there", shadowOf(app).getNextStartedService());
    }

    @Test
    public void theServiceLooksForItself() {
        ServiceController<WaitService> service = Robolectric.buildService(WaitService.class).create();
        service.startCommand(0, 1);
        assertFalse(shadowOf(service.get()).isStoppedBySelf());
        new Store(app).opens(false);
        WaitService.update(app);
        assertTrue(shadowOf(service.get()).isStoppedBySelf());
        service.destroy();

        // Switched off again before it had begun.
        service = Robolectric.buildService(WaitService.class).create();
        assertEquals(Service.START_NOT_STICKY, service.get().onStartCommand(null, 0, 1));
        assertNotNull("Android wants to see one all the same", shadowOf(service.get()).getLastForegroundNotification());
        assertTrue(shadowOf(service.get()).isStoppedBySelf());
        service.destroy();
    }

    @Test
    public void aNewTvHasItSwitchedOff() {
        app.getSharedPreferences("tv", 0).edit().clear().commit();
        assertFalse(WaitService.on(app));
        assertEquals(Set.of(), new Store(app).load());
    }

    @Override
    public void update() {
    }

    @Override
    public void play(Stream stream, boolean again, boolean relayed) {
        calls.add("play " + stream.id + " " + again);
    }

    @Override
    public void command(String what, long ms) {
        calls.add(what);
    }

    @Override
    public void choose(String kind, String id) {
        calls.add(kind + " " + id);
    }

    @Override
    public void showCode(String code) {
        this.code = code;
    }
}
