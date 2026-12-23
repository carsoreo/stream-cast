package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import com.carsoreo.streamcast.link.PrivateAddress;
import com.carsoreo.streamcast.link.TvServer;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.Deque;

/** Looks for TVs on the home network. */
final class TvFinder implements NsdManager.DiscoveryListener {

    /** Called in the main thread. */
    interface Listener {
        void found(String name, String address);
    }

    private static final int LOOKUP_MS = 5_000;

    private final NsdManager nsd;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Listener listener;
    /** Android looks up one address at a time. */
    private final Deque<NsdServiceInfo> waiting = new ArrayDeque<>();
    private boolean busy;
    private int lookup;
    private boolean stopped;

    TvFinder(Context context, Listener listener) {
        this.listener = listener;
        nsd = context.getSystemService(NsdManager.class);
        if (nsd != null) nsd.discoverServices(TvServer.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, this);
    }

    void stop() {
        if (stopped) return;
        stopped = true;
        try {
            if (nsd != null) nsd.stopServiceDiscovery(this);
        } catch (IllegalArgumentException e) {
            // It never started.
        }
    }

    @Override
    public void onServiceFound(NsdServiceInfo service) {
        handler.post(() -> {
            waiting.add(service);
            next();
        });
    }

    @SuppressWarnings("deprecation")          // the ways that replace these need Android 14
    private void next() {
        if (busy || stopped || waiting.isEmpty()) return;
        busy = true;
        int current = ++lookup;
        handler.postDelayed(() -> resolved(current, null), LOOKUP_MS);          // for a TV that has gone, there may never be an answer
        nsd.resolveService(waiting.remove(), new NsdManager.ResolveListener() {
            @Override
            public void onResolveFailed(NsdServiceInfo service, int error) {
                handler.post(() -> resolved(current, null));
            }

            @Override
            public void onServiceResolved(NsdServiceInfo service) {
                handler.post(() -> resolved(current, service));
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void resolved(int from, NsdServiceInfo service) {
        if (from != lookup || !busy) return;
        busy = false;
        InetAddress host = service == null ? null : service.getHost();
        if (!stopped && host instanceof Inet4Address && PrivateAddress.ok(host)) listener.found(service.getServiceName(), host.getHostAddress() + ":" + service.getPort());
        next();
    }

    @Override
    public void onServiceLost(NsdServiceInfo service) {
    }

    @Override
    public void onDiscoveryStarted(String type) {
    }

    @Override
    public void onDiscoveryStopped(String type) {
    }

    @Override
    public void onStartDiscoveryFailed(String type, int error) {
    }

    @Override
    public void onStopDiscoveryFailed(String type, int error) {
    }
}
