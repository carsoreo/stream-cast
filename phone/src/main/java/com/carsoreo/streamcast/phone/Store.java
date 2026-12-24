package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.content.SharedPreferences;

import com.carsoreo.streamcast.link.Saved;

import java.util.Set;

/** The TVs this phone is paired with, the saved pages and the last one. */
final class Store {

    private final SharedPreferences preferences;

    Store(Context context) {
        preferences = context.getSharedPreferences("phone", Context.MODE_PRIVATE);
    }

    /** Null when not paired. */
    String token(String tv) {
        return preferences.getString("token " + tv, null);
    }

    void paired(String tv, String token) {
        preferences.edit().putString("token " + tv, token).apply();
    }

    void used(String tv, String address) {
        preferences.edit().putString("last tv", tv).putString("last address", address).apply();
    }

    String lastTv() {
        return preferences.getString("last tv", null);
    }

    String lastAddress() {
        return preferences.getString("last address", null);
    }

    /** What is on the TV, to go on with it when Android has closed the app meanwhile. Null when nothing is. */
    String cast() {
        return preferences.getString("cast", null);
    }

    void cast(String cast) {
        preferences.edit().putString("cast", cast).apply();
    }

    Saved saved() {
        return Saved.parse(preferences.getString("saved", null));
    }

    void saved(Saved saved) {
        preferences.edit().putString("saved", saved.toJson()).apply();
    }

    /** Hosts of pages that may show advertising. */
    Set<String> adsAllowed() {
        return preferences.getStringSet("ads allowed", Set.of());
    }

    void adsAllowed(Set<String> hosts) {
        preferences.edit().putStringSet("ads allowed", hosts).apply();
    }

    String page() {
        return preferences.getString("page", null);
    }

    void page(String url) {
        preferences.edit().putString("page", url).apply();
    }
}
