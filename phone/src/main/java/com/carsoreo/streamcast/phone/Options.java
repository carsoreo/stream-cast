package com.carsoreo.streamcast.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.carsoreo.streamcast.link.Choice;

import java.util.List;

/** Subtitles, sound and quality of what is on the TV. Shows what the TV says, also when somebody changes it there meanwhile. */
final class Options {

    private final Activity activity;
    private AlertDialog dialog;
    /** Null while the kinds are shown. */
    private String kind;
    private List<Choice> shown = List.of();
    private final Kinds kinds = new Kinds();

    Options(Activity activity) {
        this.activity = activity;
    }

    void show() {
        shown = now();
        if (shown.isEmpty()) return;
        if (shown.size() == 1) {
            show(shown.get(0));
            return;
        }
        hide();
        dialog = new AlertDialog.Builder(activity).setTitle(R.string.options).setAdapter(kinds, null).setNegativeButton(R.string.close, null).create();
        dialog.show();
        dialog.getListView().setOnItemClickListener((list, view, at, id) -> show(shown.get(at)));
    }

    private void show(Choice choice) {
        hide();
        kind = choice.kind;
        CharSequence[] names = new CharSequence[choice.options.size()];
        for (int i = 0; i < names.length; i++) names[i] = choice.options.get(i).name;
        boolean further = shown.size() > 1;
        dialog = new AlertDialog.Builder(activity).setTitle(name(kind)).setNegativeButton(further ? R.string.back : R.string.close, (d, i) -> {
            if (further) show();
        }).setSingleChoiceItems(names, choice.at(), (d, at) -> {
            Session session = CastService.session();
            if (session != null) session.choose(choice.kind, choice.options.get(at).id);
            hide();
        }).setOnKeyListener((d, key, event) -> {
            // As on the TV: back to where one came from.
            if (!further || key != KeyEvent.KEYCODE_BACK) return false;
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) show();
            return true;
        }).show();
    }

    void hide() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
        kind = null;
    }

    /** The TV has said something new. */
    void changed() {
        if (dialog == null || !dialog.isShowing()) return;
        List<Choice> now = now();
        if (Choice.toJson(now).toString().equals(Choice.toJson(shown).toString())) return;
        Choice before = kind == null ? null : Choice.of(shown, kind), after = kind == null ? null : Choice.of(now, kind);
        shown = now;
        if (now.isEmpty() || kind != null && (after == null || !same(before, after))) hide();
        else if (kind == null) kinds.notifyDataSetChanged();
        else if (after.at() >= 0) dialog.getListView().setItemChecked(after.at(), true);
    }

    /** The same list: a tap still means what stands there. */
    private static boolean same(Choice a, Choice b) {
        if (a == null || a.options.size() != b.options.size()) return false;
        for (int i = 0; i < a.options.size(); i++) if (!a.options.get(i).id.equals(b.options.get(i).id)) return false;
        return true;
    }

    private static List<Choice> now() {
        Session session = CastService.session();
        return session == null ? List.of() : session.choices();
    }

    private String name(String kind) {
        return activity.getString(kind.equals(Choice.SUBTITLES) ? R.string.subtitles : kind.equals(Choice.AUDIO) ? R.string.audio : R.string.quality);
    }

    private final class Kinds extends BaseAdapter {
        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Object getItem(int at) {
            return null;
        }

        @Override
        public long getItemId(int at) {
            return at;
        }

        @Override
        public View getView(int at, View old, ViewGroup parent) {
            View row = old != null ? old : activity.getLayoutInflater().inflate(R.layout.row, parent, false);
            ((TextView) row.findViewById(R.id.row_name)).setText(name(shown.get(at).kind));
            ((TextView) row.findViewById(R.id.row_below)).setText(shown.get(at).nowName());
            row.findViewById(R.id.row_play).setVisibility(View.GONE);
            int edge = Math.round(24 * activity.getResources().getDisplayMetrics().density);          // where the title begins
            row.setPadding(edge, row.getPaddingTop(), edge, row.getPaddingBottom());
            return row;
        }
    }
}
