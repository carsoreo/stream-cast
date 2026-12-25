package com.carsoreo.streamcast.phone;

import android.app.Activity;
import android.app.AlertDialog;

import com.carsoreo.streamcast.link.Marks;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;

/** What a long press offers: a list of things to do with something. */
final class Offer {

    private final Activity activity;
    private final CharSequence title;
    private final List<CharSequence> names = new ArrayList<>();
    private final List<Runnable> deeds = new ArrayList<>();

    Offer(Activity activity, CharSequence title) {
        this.activity = activity;
        this.title = title;
    }

    Offer add(CharSequence name, Runnable deed) {
        names.add(name);
        deeds.add(deed);
        return this;
    }

    Offer add(int name, Runnable deed) {
        return add(activity.getString(name), deed);
    }

    /** @param hide gets the time until which it is hidden, 0 for good */
    Offer hide(int today, int forGood, LongConsumer hide) {
        add(today, () -> hide.accept(Marks.endOfDay(System.currentTimeMillis(), ZoneId.systemDefault())));
        return add(forGood, () -> hide.accept(0));
    }

    void show() {
        new AlertDialog.Builder(activity).setTitle(title).setItems(names.toArray(new CharSequence[0]), (d, at) -> deeds.get(at).run()).show();
    }
}
