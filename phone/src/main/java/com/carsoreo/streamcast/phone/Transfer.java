package com.carsoreo.streamcast.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.carsoreo.streamcast.link.Marks;
import com.carsoreo.streamcast.link.Saved;
import com.carsoreo.streamcast.link.SavedFile;
import com.carsoreo.streamcast.link.Urls;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The saved pages to a file and back, with Android's own dialogs: they need no permission. */
final class Transfer {

    private static final int SAVE = 21, OPEN = 22;
    private static final String TYPE = "application/json";
    /** What fits on a screen without looking like a list to work through. */
    private static final int MOST_NAMES = 12;

    private final Activity activity;
    private final Store store;
    private final Runnable added;

    /** @param added there are more saved pages now */
    Transfer(Activity activity, Store store, Runnable added) {
        this.activity = activity;
        this.store = store;
        this.added = added;
    }

    boolean hasSomething() {
        return !store.saved().pages.isEmpty();
    }

    void export() {
        SavedFile file = file();
        List<String> words = new ArrayList<>(List.of(counts(file.pages.size(), file.favourites.size() + file.words.size())));
        if (!file.leftOut.isEmpty()) words.add(activity.getString(R.string.left_out, names(file.leftOut)));
        if (!file.shortened.isEmpty()) words.add(activity.getString(R.string.without_key, names(file.shortened)));
        new AlertDialog.Builder(activity).setTitle(R.string.export_pages).setMessage(String.join("\n\n", words)).setNeutralButton(R.string.cancel, null)
                .setNegativeButton(R.string.save, (d, i) -> ask(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(TYPE).putExtra(Intent.EXTRA_TITLE, fileName()), SAVE))
                .setPositiveButton(R.string.share, (d, i) -> share(file)).show();
    }

    void open() {
        ask(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), OPEN);          // many file managers know no type for it
    }

    private void ask(Intent intent, int request) {
        try {
            activity.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request);
        } catch (ActivityNotFoundException e) {
            say(R.string.no_files);
        }
    }

    /** What the dialog for files has said. */
    void result(int request, int result, Intent answer) {
        Uri uri = answer == null || result != Activity.RESULT_OK ? null : answer.getData();
        if (uri == null) return;
        // The file may be somewhere on the internet.
        if (request == SAVE) {
            byte[] bytes = bytes(file());
            new Thread(() -> {
                int said = R.string.saved_file;
                try (OutputStream out = activity.getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(bytes);
                } catch (IOException | RuntimeException e) {
                    said = R.string.not_written;
                }
                int words = said;
                activity.runOnUiThread(() -> say(words));
            }, "save-file").start();
        } else if (request == OPEN) {
            new Thread(() -> {
                SavedFile file = read(uri);
                activity.runOnUiThread(() -> ask(file));
            }, "open-file").start();
        }
    }

    private SavedFile read(Uri uri) {
        try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] some = new byte[8_192];
            for (int n; in != null && (n = in.read(some)) > 0; ) {
                all.write(some, 0, n);
                if (all.size() > SavedFile.MOST_BYTES) return null;
            }
            return SavedFile.parse(all.toString(StandardCharsets.UTF_8.name()));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Shows what would be new: after that, these pages are opened by themselves. */
    void ask(SavedFile file) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (file == null) {
            say(R.string.not_our_file);
            return;
        }
        Saved saved = store.saved();
        List<String> pages = new ArrayList<>();
        for (Map.Entry<String, String> page : file.pages.entrySet()) {
            String host = Urls.host(page.getKey());
            if (!saved.has(page.getKey())) pages.add(page.getValue().equals(host) ? host : page.getValue() + "  ·  " + host);
        }
        Marks marks = store.onNow().marks;
        List<String> favourites = new ArrayList<>(file.favourites), all = new ArrayList<>(file.words);
        favourites.removeAll(marks.favourites());
        all.removeIf(marks::has);
        favourites.addAll(all);
        if (pages.isEmpty() && favourites.isEmpty()) {
            say(R.string.nothing_new);
            return;
        }
        String words = counts(pages.size(), favourites.size()) + (pages.isEmpty() ? "" : "\n\n" + String.join("\n", few(pages)));
        new AlertDialog.Builder(activity).setTitle(R.string.import_pages).setMessage(words).setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.add, (d, i) -> {
            store.saved(file.into(store.saved()));
            file.into(marks);
            store.keepOnNow();
            added.run();
        }).show();
    }

    private void share(SavedFile file) {
        File folder = new File(activity.getCacheDir(), "share"), there = new File(folder, fileName());
        try {
            folder.mkdirs();
            File[] before = folder.listFiles();
            if (before != null) for (File old : before) old.delete();
            Files.write(there.toPath(), bytes(file));
        } catch (IOException e) {
            say(R.string.not_written);
            return;
        }
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".files", there);
        Intent send = new Intent(Intent.ACTION_SEND).setType(TYPE).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(null, uri));
        activity.startActivity(Intent.createChooser(send, null));
    }

    private SavedFile file() {
        return SavedFile.of(store.saved(), store.onNow().marks);
    }

    private static byte[] bytes(SavedFile file) {
        return file.toJson().getBytes(StandardCharsets.UTF_8);
    }

    private static String fileName() {
        return "stream-cast-" + LocalDate.now() + ".json";
    }

    private String counts(int pages, int favourites) {
        List<String> words = new ArrayList<>();
        if (pages > 0 || favourites == 0) words.add(activity.getResources().getQuantityString(R.plurals.pages, pages, pages));
        if (favourites > 0) words.add(activity.getResources().getQuantityString(R.plurals.favourites_count, favourites, favourites));
        return String.join("  ·  ", words);
    }

    private static String names(List<String> names) {
        return String.join(", ", few(names));
    }

    private static List<String> few(List<String> names) {
        if (names.size() <= MOST_NAMES) return names;
        List<String> few = new ArrayList<>(names.subList(0, MOST_NAMES));
        few.add("+" + (names.size() - MOST_NAMES));
        return few;
    }

    private void say(int words) {
        Toast.makeText(activity, words, Toast.LENGTH_SHORT).show();
    }
}
