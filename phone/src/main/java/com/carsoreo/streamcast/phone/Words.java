package com.carsoreo.streamcast.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.carsoreo.streamcast.link.Marks;

/** The words that put something on top, such as the name of a team: all of them, to add one or take one away. */
final class Words {

    private final Activity activity;
    private final Store store;
    private final Marks marks;
    private final Runnable changed;
    private LinearLayout list;

    Words(Activity activity, Store store, Runnable changed) {
        this.activity = activity;
        this.store = store;
        this.changed = changed;
        marks = store.onNow().marks;
    }

    void show() {
        View all = activity.getLayoutInflater().inflate(R.layout.words, null);
        EditText field = all.findViewById(R.id.words_field);
        list = all.findViewById(R.id.words_list);
        all.findViewById(R.id.words_add).setOnClickListener(v -> add(field));
        field.setOnEditorActionListener((v, action, event) -> {
            add(field);
            return true;
        });
        fill();
        new AlertDialog.Builder(activity).setTitle(R.string.favourite_teams).setView(all).setPositiveButton(R.string.close, null).show();
    }

    private void add(EditText field) {
        if (marks.add(field.getText().toString())) changed();
        field.setText("");
    }

    private void changed() {
        store.keepOnNow();
        fill();
        changed.run();
    }

    /** The last one first: there one sees that it has worked. */
    private void fill() {
        list.removeAllViews();
        for (String word : marks.words()) {
            View row = activity.getLayoutInflater().inflate(R.layout.word, list, false);
            ((TextView) row.findViewById(R.id.word)).setText(word);
            View remove = row.findViewById(R.id.word_remove);
            remove.setContentDescription(activity.getString(R.string.remove_word, word));
            remove.setOnClickListener(v -> {
                marks.remove(word);
                changed();
            });
            list.addView(row, 0);
        }
    }
}
