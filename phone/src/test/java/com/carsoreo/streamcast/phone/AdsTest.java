package com.carsoreo.streamcast.phone;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** With the lists that are in the app. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AdsTest {

    private static final String PAGE = "https://hub.example/today";

    @Test
    public void bothListsCountAndPlayersStayWhole() {
        Context context = RuntimeEnvironment.getApplication();
        Ads.load(context);
        Ads.finishReading();
        assertTrue("own list", Ads.is("https://ad.doubleclick.net/x", PAGE));
        assertTrue("long list", Ads.is("https://a.0.07c225f3.online/x", PAGE));
        for (String host : new String[]{"imasdk.googleapis.com", "cdn.jsdelivr.net", "cdnjs.cloudflare.com", "unpkg.com", "ssl.p.jwpcdn.com", "content.jwplatform.com", "player.vimeo.com",
                "www.youtube.com", "challenges.cloudflare.com", "cdn.plyr.io", "vjs.zencdn.net", "duckduckgo.com", "hub.example"}) {
            assertFalse(host, Ads.is("https://" + host + "/x", PAGE));
        }
        assertFalse("a site's own files", Ads.is("https://cdn.popads.net/x", "https://www.popads.net/"));

        new Store(context).adsAllowed(Set.of("www.hub.example"));
        Ads.load(context);
        assertFalse("allowed on this site", Ads.is("https://ad.doubleclick.net/x", PAGE));
        assertTrue("but not on another", Ads.is("https://ad.doubleclick.net/x", "https://other.example/"));
    }
}
