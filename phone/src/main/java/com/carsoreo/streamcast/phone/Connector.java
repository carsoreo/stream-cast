package com.carsoreo.streamcast.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.InputFilter;
import android.text.InputType;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.carsoreo.streamcast.link.PrivateAddress;
import com.carsoreo.streamcast.link.TvLink;
import com.carsoreo.streamcast.link.TvServer;

import org.json.JSONObject;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** From "Play on TV" to a TV that knows this phone: finds it, and pairs the first time. */
final class Connector {

    interface Ready {
        void ready(TvLink tv);
    }

    private interface Call<T> {
        T run() throws IOException;
    }

    private interface Then<T> {
        void run(T result, IOException error);
    }

    private final Activity activity;
    private final Store store;
    private final ExecutorService calls = Executors.newCachedThreadPool();
    private TvFinder finder;
    private AlertDialog dialog;

    Connector(Activity activity, Store store) {
        this.activity = activity;
        this.store = store;
    }

    /** The TV of the last time when it answers, else a list. */
    void connect(boolean choose, Ready ready) {
        String address = store.lastAddress();
        String id = store.lastTv();
        if (choose || address == null || id == null) {
            choose(ready);
            return;
        }
        say(R.string.connecting);
        in(() -> link(address), (tv, error) -> {
            if (error == null && tv != null && id.equals(tv.id) && tv.known) use(tv, ready);
            else choose(ready);
        });
    }

    void close() {
        if (finder != null) finder.stop();
        finder = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
        calls.shutdown();
    }

    private static final class Tv {
        String id;
        String address;
        String token;
        boolean known;
    }

    /** First without the token: it is only for the TV it came from. */
    private Tv link(String address) throws IOException {
        Tv tv = new Tv();
        tv.address = address;
        tv.id = new TvLink(address, null).hello().optString("id");
        tv.token = store.token(tv.id);
        JSONObject again = tv.token == null ? null : new TvLink(address, tv.token).hello();
        tv.known = again != null && again.optBoolean("paired");
        return tv;
    }

    private void use(Tv tv, Ready ready) {
        store.used(tv.id, tv.address);
        ready.ready(new TvLink(tv.address, tv.token));
    }

    private void choose(Ready ready) {
        LinearLayout list = column();
        TextView searching = new TextView(activity, null, 0, R.style.Text_Quiet);
        searching.setText(R.string.searching);
        searching.setPadding(0, dp(8), 0, dp(16));
        list.addView(searching);
        EditText address = field(R.string.by_address, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        list.addView(address);
        show(R.string.choose_tv, list, () -> {
            String clean = PrivateAddress.clean(address.getText().toString(), TvServer.PORT);
            if (clean == null) {
                say(R.string.no_address);
                return false;
            }
            pick(clean, ready);
            return true;
        });
        Set<String> known = new HashSet<>();
        if (finder != null) finder.stop();
        TvFinder mine = finder = new TvFinder(activity, (name, at) -> {
            if (!known.add(at)) return;
            TextView tv = new TextView(activity, null, 0, R.style.Button);
            tv.setText(name);
            tv.setOnClickListener(v -> {
                dialog.dismiss();
                pick(at, ready);
            });
            LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
            wide.bottomMargin = dp(8);
            list.addView(tv, list.getChildCount() - 1, wide);
            searching.setVisibility(android.view.View.GONE);
        });
        dialog.setOnDismissListener(d -> {
            mine.stop();
            if (finder == mine) finder = null;
        });
    }

    private void pick(String address, Ready ready) {
        in(() -> {
            Tv tv = link(address);
            if (!tv.known) new TvLink(address, null).startPairing();
            return tv;
        }, (tv, error) -> {
            if (error != null) say(error instanceof TvLink.Refused && ((TvLink.Refused) error).status == 429 ? R.string.code_wait : R.string.no_tv);
            else if (tv.known) use(tv, ready);
            else askCode(tv, ready);
        });
    }

    private void askCode(Tv tv, Ready ready) {
        LinearLayout list = column();
        EditText code = field(R.string.code, InputType.TYPE_CLASS_NUMBER);
        code.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        code.setTextSize(28);
        code.setLetterSpacing(0.3f);
        list.addView(code);
        show(R.string.code, list, () -> {
            in(() -> new TvLink(tv.address, null).pair(code.getText().toString()), (token, error) -> {
                if (error == null) {
                    dialog.dismiss();
                    tv.token = token;
                    store.paired(tv.id, token);
                    use(tv, ready);
                } else {
                    code.setText("");
                    say(error instanceof TvLink.Refused ? R.string.wrong_code : R.string.no_tv);
                }
            });
            return false;
        });
        code.requestFocus();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
    }

    private interface Ok {
        /** True when the dialog can go. */
        boolean ok();
    }

    private void show(int title, LinearLayout content, Ok ok) {
        if (dialog != null) dialog.dismiss();
        dialog = new AlertDialog.Builder(activity).setTitle(title).setView(content).setPositiveButton(R.string.ok, null).setNegativeButton(R.string.cancel, null).create();
        dialog.show();
        AlertDialog shown = dialog;
        shown.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (ok.ok()) shown.dismiss();
        });
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(24), dp(16), dp(24), dp(8));
        return column;
    }

    private EditText field(int hint, int type) {
        EditText field = new EditText(activity);
        field.setHint(hint);
        field.setInputType(type);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setBackgroundResource(R.drawable.button_quiet);
        field.setPadding(dp(16), dp(12), dp(16), dp(12));
        field.setHintTextColor(activity.getColor(R.color.text_quiet));
        return field;
    }

    private int dp(int dp) {
        return Math.round(dp * activity.getResources().getDisplayMetrics().density);
    }

    private void say(int text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    private <T> void in(Call<T> call, Then<T> then) {
        calls.execute(() -> {
            T result = null;
            IOException error = null;
            try {
                result = call.run();
            } catch (IOException e) {
                error = e;
            }
            T got = result;
            IOException failed = error;
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) then.run(got, failed);
            });
        });
    }
}
