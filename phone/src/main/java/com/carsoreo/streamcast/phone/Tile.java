package com.carsoreo.streamcast.phone;

import android.annotation.SuppressLint;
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

    private void show() {
        android.service.quicksettings.Tile tile = getQsTile();
        if (tile == null) return;
        Session session = CastService.session();
        String title = session != null ? session.title() : CastService.lookingFor();
        boolean on = title != null;
        tile.setState(on ? android.service.quicksettings.Tile.STATE_ACTIVE : android.service.quicksettings.Tile.STATE_INACTIVE);
        tile.setLabel(on ? title : getString(R.string.app_name));
        String below = session != null ? CastService.words(this, session) : on ? getString(R.string.checking) : null;
        if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle(below);
        tile.setContentDescription(on ? title + ", " + below : null);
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
