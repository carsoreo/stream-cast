package com.carsoreo.streamcast.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

import com.carsoreo.streamcast.link.Pairing;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** What the TV remembers: its own id and the hashes of the phones' tokens. */
final class Store implements Pairing.Store {

    private final SharedPreferences preferences;

    Store(Context context) {
        preferences = context.getSharedPreferences("tv", Context.MODE_PRIVATE);
    }

    String id() {
        String id = preferences.getString("id", null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            preferences.edit().putString("id", id).apply();
        }
        return id;
    }

    static String name(Context context) {
        String name = Settings.Global.getString(context.getContentResolver(), Settings.Global.DEVICE_NAME);
        return name == null || name.trim().isEmpty() ? Build.MODEL : name.trim();
    }

    /** "Open when casting" is switched on; whether Android allows it is another matter, see {@link WaitService#on}. */
    boolean opens() {
        return preferences.getBoolean("opens", false);
    }

    void opens(boolean now) {
        preferences.edit().putBoolean("opens", now).apply();
    }

    @Override
    public Set<String> load() {
        return new HashSet<>(preferences.getStringSet("phones", Set.of()));
    }

    @Override
    public void save(Set<String> hashes) {
        preferences.edit().putStringSet("phones", hashes).commit();
    }
}
