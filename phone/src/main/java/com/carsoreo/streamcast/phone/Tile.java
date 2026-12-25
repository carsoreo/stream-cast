package com.carsoreo.streamcast.phone;

import android.annotation.SuppressLint;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.TileService;

/** What is on the TV, in Android's quick settings. A tap opens the remote. Android calls it whenever they are pulled down. */
public final class Tile extends TileService {

    private final Runnable changed = this::show;

    @Override
    public void onStartListening() {
        CastService.watch(changed);
        show();
    }

    @Override
    public void onStopListening() {
        CastService.unwatch(changed);
    }

    /** Nor any more, when Android has not said so before. */
    @Override
    public boolean onUnbind(Intent intent) {
        CastService.unwatch(changed);
        return super.onUnbind(intent);
    }

    private void show() {
        android.service.quicksettings.Tile tile = getQsTile();
        if (tile == null) return;
        Session session = CastService.session();
        String title = session != null ? session.title() : CastService.lookingFor();
        boolean on = title != null;
        tile.setState(on ? android.service.quicksettings.Tile.STATE_ACTIVE : android.service.quicksettings.Tile.STATE_INACTIVE);
        // The quick settings can be pulled down on a locked phone, by anybody: then only that something is on.
        String shown = on && !getSystemService(KeyguardManager.class).isDeviceLocked() ? title : getString(R.string.app_name);
        tile.setLabel(shown);
        String below = session != null ? CastService.words(this, session) : on ? getString(R.string.checking) : null;
        if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle(below);
        tile.setContentDescription(on ? shown + ", " + below : null);
        tile.updateTile();
    }

    @Override
    public void onClick() {
        if (isLocked()) unlockAndRun(this::open);
        else open();
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")          // the new way starts with Android 14, and there the old one is gone
    @SuppressWarnings("deprecation")
    private void open() {
        Intent remote = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, remote, PendingIntent.FLAG_IMMUTABLE));
        else startActivityAndCollapse(remote);
    }
}
