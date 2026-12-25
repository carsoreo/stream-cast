package com.carsoreo.streamcast.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import com.carsoreo.streamcast.link.OnNow;
import com.carsoreo.streamcast.link.Saved;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/** The saved pages by way of a file, between two phones. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, shadows = NowListTest.NoServiceWorkers.class)
public class TransferTest {

    private static final String A = "https://a.example/";
    private static final Uri FILE = Uri.parse("content://files.example/1");

    private MainActivity activity;
    private Transfer transfer;
    private Store store;

    @Before
    public void start() {
        Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("phone", Context.MODE_PRIVATE).edit().putString("page", A).putString("token tv", "secret of the tv").putString("last address", "192.168.1.30:47810").commit();
        store = new Store(app);
        store.saved(Saved.parse(null).with(A, "Sports").with("http://192.168.1.20/", "My cameras").with("https://b.example/?token=1", "Second").worked(A, Set.of(A + "way/1")));
        OnNow now = store.onNow();
        for (OnNow.Way way : now.ways()) now.gone(way.url);
        now.plays(new OnNow.Way(A + "1", A, "North - South", "Football", true, 0, 0, System.currentTimeMillis(), Set.of(A)));
        for (String word : now.marks.words()) now.marks.remove(word);
        for (OnNow.Entry entry : now.entries(System.currentTimeMillis())) now.marks.favourite(entry, true);
        activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        transfer = ReflectionHelpers.getField(activity, "transfer");
    }

    private static void settle() throws InterruptedException {
        for (Thread thread : Thread.getAllStackTraces().keySet()) if (thread.getName().endsWith("-file")) thread.join(5_000);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private String shared() throws Exception {
        transfer.export();
        AlertDialog dialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
        assertEquals("2 pages  ·  1 favorite\n\nLeft out, at home or with a key: My cameras\n\nWithout its key: Second", ((TextView) dialog.findViewById(android.R.id.message)).getText().toString());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        Intent chosen = shadowOf(activity).getNextStartedActivity();
        assertEquals(Intent.ACTION_CHOOSER, chosen.getAction());
        Intent send = chosen.getParcelableExtra(Intent.EXTRA_INTENT);
        assertTrue((send.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        Uri uri = send.getParcelableExtra(Intent.EXTRA_STREAM);
        assertEquals(activity.getPackageName() + ".files", uri.getAuthority());
        return new String(Files.readAllBytes(new File(activity.getCacheDir(), "share/" + uri.getLastPathSegment()).toPath()), StandardCharsets.UTF_8);
    }

    private void open(String text) throws InterruptedException {
        transfer.open();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, shadowOf(activity).getNextStartedActivityForResult().intent.getAction());
        shadowOf(activity.getContentResolver()).registerInputStream(FILE, new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        activity.onActivityResult(22, Activity.RESULT_OK, new Intent().setData(FILE));
        settle();
    }

    @Test
    public void fromOnePhoneToAnother() throws Exception {
        String file = shared();
        assertEquals(1, new JSONObject(file).getInt("format"));
        for (String no : new String[]{"192.168", "secret", "token", "way", "cameras"}) assertFalse(no, file.contains(no));
        // A new phone.
        store.saved(Saved.parse(null).with(A, "My name"));
        store.onNow().marks.favourites().forEach(one -> store.onNow().marks.favourite(store.onNow().entries(System.currentTimeMillis()).get(0), false));
        assertTrue(store.onNow().marks.favourites().isEmpty());
        open(file);
        AlertDialog dialog = (AlertDialog) ShadowAlertDialog.getLatestDialog();
        assertEquals("1 page  ·  1 favorite\n\nSecond  ·  b.example", ((TextView) dialog.findViewById(android.R.id.message)).getText().toString());
        assertEquals("nothing before somebody says so", 1, store.saved().pages.size());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        settle();
        assertEquals(2, store.saved().pages.size());
        assertEquals("My name", store.saved().pages.get(0).name);
        assertEquals("[north / south # football]", store.onNow().marks.favourites().toString());
        assertEquals(View.VISIBLE, activity.findViewById(R.id.now_list).getVisibility());
        open(file);
        assertEquals("Nothing new", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void somethingElse() throws Exception {
        open("{\"pages\": []}");
        assertEquals("Not a Stream Cast file", ShadowToast.getTextOfLatestToast());
        activity.onActivityResult(22, Activity.RESULT_CANCELED, null);
        activity.onActivityResult(22, Activity.RESULT_OK, new Intent().setData(Uri.parse("content://nobody.example/1")));
        settle();
        assertEquals("Not a Stream Cast file", ShadowToast.getTextOfLatestToast());
        for (String deep : new String[]{"{\"app\": \"Stream Cast\", \"pages\": " + "[".repeat(900_000), "{\"a\":".repeat(200_000)}) {
            ShadowToast.reset();
            open(deep);
            assertEquals("Not a Stream Cast file", ShadowToast.getTextOfLatestToast());
        }
        assertEquals(3, store.saved().pages.size());
    }

    @Test
    public void saved() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        shadowOf(activity.getContentResolver()).registerOutputStream(FILE, out);
        activity.onActivityResult(21, Activity.RESULT_OK, new Intent().setData(FILE));
        settle();
        assertEquals("File saved", ShadowToast.getTextOfLatestToast());
        assertTrue(out.toString().contains("a.example"));
        assertNull(shadowOf(activity).getNextStartedActivity());
    }
}
