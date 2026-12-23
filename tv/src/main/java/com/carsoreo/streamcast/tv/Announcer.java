package com.carsoreo.streamcast.tv;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import com.carsoreo.streamcast.link.TvServer;

/** Makes the TV known on the home network. */
final class Announcer implements NsdManager.RegistrationListener {

    private final NsdManager nsd;
    private boolean on;

    Announcer(Context context) {
        nsd = context.getSystemService(NsdManager.class);
    }

    void start(String name, int port) {
        if (nsd == null || on) return;
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(name);
        info.setServiceType(TvServer.SERVICE_TYPE);
        info.setPort(port);
        on = true;
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, this);
    }

    void stop() {
        if (!on) return;
        on = false;
        try {
            nsd.unregisterService(this);
        } catch (IllegalArgumentException e) {
            // It was never registered; the address typed by hand still works.
        }
    }

    @Override
    public void onRegistrationFailed(NsdServiceInfo info, int error) {
    }

    @Override
    public void onUnregistrationFailed(NsdServiceInfo info, int error) {
    }

    @Override
    public void onServiceRegistered(NsdServiceInfo info) {
    }

    @Override
    public void onServiceUnregistered(NsdServiceInfo info) {
    }
}
