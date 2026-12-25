package com.carsoreo.streamcast.tv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;

/** "Open when casting": keeps the {@link Reception} there while the app is not on the screen. Does nothing else, and holds nothing awake. */
public final class WaitService extends Service {

    private static final int NOTIFICATION = 1;
    private static final String CHANNEL = "wait";

    private static WaitService running;

    /** Since Android 10 only apps that may show themselves over others can come to the screen on their own. */
    static boolean allowed(Context context) {
        return Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(context);
    }

    static boolean on(Context context) {
        return new Store(context).opens() && allowed(context);
    }

    /** Runs or not, as it is switched on and allowed now. */
    static void update(Context context) {
        if (!on(context)) {
            // One that is only on its way must begin before it may end, or Android ends the app: it looks for itself then.
            if (running != null) running.stopSelf();
            return;
        }
        try {
            context.startForegroundService(new Intent(context, WaitService.class));
        } catch (IllegalStateException e) {
            // Not from the background on this TV: from the next time the app is open.
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = this;
        NotificationChannel channel = new NotificationChannel(CHANNEL, getString(R.string.opens), NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            else startForeground(NOTIFICATION, notification());
        } catch (IllegalStateException e) {
            stopSelf();          // Android started it again after it was closed, and does not let it stay
            return START_NOT_STICKY;
        }
        if (!on(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Reception.of(this).wait(true);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        running = null;
        Reception.of(this).wait(false);
    }

    private Notification notification() {
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_cast)
                .setColor(getColor(R.color.accent))
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.ready))
                .setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
