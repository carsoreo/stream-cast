package com.carsoreo.streamcast.tv;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.carsoreo.streamcast.link.Choice;

import java.util.List;

/** Over the picture: subtitles, sound and quality, one line each; OK on a line shows what there is. */
final class ChoicePanel {

    interface Listener {
        void chosen(String kind, String id);
    }

    private final View panel;
    private final TextView title;
    private final LinearLayout rows;
    private final Listener listener;
    private List<Choice> choices = List.of();
    /** The kind whose options are shown, or null. */
    private String open;
    private String shown = "";

    ChoicePanel(View panel, Listener listener) {
        this.panel = panel;
        this.listener = listener;
        title = panel.findViewById(R.id.choices_title);
        rows = panel.findViewById(R.id.choices_rows);
    }

    boolean visible() {
        return panel.getVisibility() == View.VISIBLE;
    }

    void show(List<Choice> now) {
        if (now.isEmpty()) return;
        choices = now;
        open = null;
        panel.setVisibility(View.VISIBLE);
        fill(0);
    }

    void hide() {
        panel.setVisibility(View.GONE);
        shown = "";
    }

    /** @return false when there was nothing to go back from: then the panel is gone */
    boolean back() {
        if (open == null) {
            hide();
            return false;
        }
        String kind = open;
        open = null;
        fill(kind);
        return true;
    }

    /** The phone has chosen something, or a new link has other tracks. */
    void update(List<Choice> now) {
        if (!visible()) return;
        if (now.isEmpty()) {
            hide();
            return;
        }
        choices = now;
        if (open != null && Choice.of(now, open) == null) open = null;
        if (content().equals(shown)) return;
        View focused = rows.getFocusedChild();
        fill(focused == null ? 0 : Math.min(rows.indexOfChild(focused), count() - 1));
    }

    private String content() {
        return open + " " + Choice.toJson(choices);
    }

    private int count() {
        return open == null ? choices.size() : Choice.of(choices, open).options.size();
    }

    private void fill(String kind) {
        fill(Math.max(0, choices.indexOf(Choice.of(choices, kind))));
    }

    private void fill(int focus) {
        shown = content();
        title.setVisibility(open == null ? View.GONE : View.VISIBLE);
        rows.removeAllViews();
        if (open == null) {
            for (Choice choice : choices) {
                View row = row(R.layout.choice, name(choice.kind));
                ((TextView) row.findViewById(R.id.choice_now)).setText(choice.nowName());
                row.setOnClickListener(v -> {
                    open = choice.kind;
                    fill(Math.max(0, Choice.of(choices, open).at()));
                });
            }
        } else {
            Choice choice = Choice.of(choices, open);
            title.setText(name(open));
            for (Choice.Option option : choice.options) {
                View row = row(R.layout.option, option.name);
                boolean on = option.id.equals(choice.now);
                row.findViewById(R.id.choice_mark).setVisibility(on ? View.VISIBLE : View.INVISIBLE);
                row.setSelected(on);
                row.setOnClickListener(v -> {
                    listener.chosen(choice.kind, option.id);
                    back();
                });
            }
        }
        rows.getChildAt(focus).requestFocus();
    }

    private View row(int layout, CharSequence name) {
        View row = LayoutInflater.from(rows.getContext()).inflate(layout, rows, false);
        ((TextView) row.findViewById(R.id.choice_name)).setText(name);
        rows.addView(row);
        return row;
    }

    private String name(String kind) {
        return rows.getResources().getString(kind.equals(Choice.SUBTITLES) ? R.string.subtitles : kind.equals(Choice.AUDIO) ? R.string.audio : R.string.quality);
    }
}
