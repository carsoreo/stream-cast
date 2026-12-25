package com.carsoreo.streamcast.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After a restart of the TV or an update of the app: waits for phones again, if that is switched on. Shows nothing. */
public final class StartReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String what = String.valueOf(intent.getAction());
        if (what.equals(Intent.ACTION_BOOT_COMPLETED) || what.equals(Intent.ACTION_MY_PACKAGE_REPLACED)) WaitService.update(context);
    }
}
