package com.carsoreo.streamcast.phone;

import android.app.KeyguardManager;
import android.os.Looper;
import android.service.quicksettings.Tile;

import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvLink;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

/** The tile in the quick settings. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {30, 34})
public class TileTest {

    @Test
    public void saysWhatIsOn() throws Exception {
        com.carsoreo.streamcast.phone.Tile service = Robolectric.setupService(com.carsoreo.streamcast.phone.Tile.class);
        service.onStartListening();
        Tile tile = service.getQsTile();
        assertEquals("Stream Cast", tile.getLabel());
        assertEquals(Tile.STATE_INACTIVE, tile.getState());
        ServerSocket silent = new ServerSocket(0, 0, InetAddress.getLoopbackAddress());          // a TV that does not answer yet
        Stream stream = Stream.parse(new JSONObject("{\"id\": \"1\", \"url\": \"https://cdn.example/a.m3u8\", \"kind\": \"HLS\", \"title\": \"Channel 5\", \"headers\": {}, \"hosts\": {}}"));
        CastService.play(service, new TvLink("127.0.0.1:" + silent.getLocalPort(), "token"), stream, 0, "https://a.example/", null, List.of());
        ServiceController<CastService> cast = Robolectric.buildService(CastService.class).create().startCommand(0, 1);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("while the quick settings are open", "Channel 5", tile.getLabel());
        assertEquals("Connecting…", tile.getSubtitle());
        assertEquals(Tile.STATE_ACTIVE, tile.getState());
        KeyguardManager lock = service.getSystemService(KeyguardManager.class);
        shadowOf(lock).setIsDeviceLocked(true);
        service.onStartListening();
        assertEquals("not for everybody who holds the phone", "Stream Cast", tile.getLabel());
        assertEquals("Connecting…", tile.getSubtitle());
        assertEquals("Stream Cast, Connecting…", tile.getContentDescription());
        assertEquals(Tile.STATE_ACTIVE, tile.getState());
        shadowOf(lock).setIsDeviceLocked(false);
        service.onStartListening();
        assertEquals("Channel 5", tile.getLabel());
        service.onStopListening();
        CastService.session().end(true);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("nobody looks", "Channel 5", tile.getLabel());
        service.onStartListening();
        assertEquals("Stream Cast", tile.getLabel());
        assertNull(tile.getSubtitle());
        CastService.watch(() -> { });
        service.onUnbind(null);
        assertEquals("Android does not always say that nobody looks any more", 1, ((Set<?>) ReflectionHelpers.getStaticField(CastService.class, "watchers")).size());
        ((Set<?>) ReflectionHelpers.getStaticField(CastService.class, "watchers")).clear();
        cast.destroy();
        silent.close();
    }
}
