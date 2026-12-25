package com.carsoreo.streamcast.link;

import org.junit.Test;

import com.carsoreo.streamcast.link.Recovery.Problem;
import com.carsoreo.streamcast.link.Recovery.Step;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DecisionsTest {

    private final Recovery tv = new Recovery();
    private final Fallback phone = new Fallback();

    @Test
    public void statuses() {
        for (int status : new int[]{401, 403, 404, 410}) assertEquals(Problem.REFUSED, Recovery.ofStatus(status));
        for (int status : new int[]{408, 429, 500, 503}) assertEquals(Problem.NETWORK, Recovery.ofStatus(status));
    }

    @Test
    public void networkErrorsAreTriedAgainForAWhile() {
        long waited = 0;
        int tries = 0;
        while (tv.next(Problem.NETWORK, 0, 0) == Step.RETRY) {
            waited += tv.waitMs();
            tries++;
        }
        assertEquals(12, tries);
        assertEquals(1 + 2 + 4 + 9 * 8, waited / 1_000);
        assertEquals("after steady playing they start over", Step.RETRY, tv.next(Problem.NETWORK, Recovery.STEADY_MS, Recovery.STEADY_MS));
        assertEquals(1_000, tv.waitMs());
    }

    @Test
    public void aRefusedLinkIsForThePhone() {
        for (int i = 0; i < 4; i++) assertEquals(Step.ASK_PHONE, tv.next(Problem.REFUSED, 100, 100));
        assertEquals(Step.GIVE_UP, tv.next(Problem.REFUSED, 100, 100));
        for (int i = 0; i < 50; i++) assertEquals("for hours", Step.ASK_PHONE, tv.next(Problem.REFUSED, 60_000, 60_000));
    }

    @Test
    public void aPageInsteadOfAVideo() {
        assertEquals(Step.GIVE_UP, tv.next(Problem.NOT_VIDEO, 0, 0));
        assertEquals(Step.ASK_PHONE, tv.next(Problem.NOT_VIDEO, 60_000, 60_000));
    }

    @Test
    public void theRest() {
        assertEquals(Step.TO_LIVE, tv.next(Problem.BEHIND_LIVE, 0, 0));
        assertEquals(Step.GIVE_UP, tv.next(Problem.FORMAT, 60_000, 60_000));
        assertEquals(Step.GIVE_UP, tv.next(Problem.PROTECTED, 0, 0));
        assertEquals("the app before may still have the decoder", Step.RETRY, new Recovery().next(Problem.DECODER, 0, 0));
        assertEquals(Step.RETRY, tv.next(Problem.OTHER, 0, 0));
    }

    @Test
    public void behindOnPurposeOrNot() {
        assertTrue(Recovery.tooFarBehind(40_000, false));
        assertFalse(Recovery.tooFarBehind(40_000, true));
        assertFalse(Recovery.tooFarBehind(20_000, false));
    }

    @Test
    public void aLinkThatRanOut() {
        for (int i = 0; i < 50; i++) assertEquals(Fallback.Step.FRESH, phone.next(120_000, false, 120_000));
    }

    @Test
    public void aLinkThatWasTooOldWhenItWasSent() {
        assertEquals(Fallback.Step.FRESH, phone.next(0, false, 600_000));
        assertEquals("the new one is refused too", Fallback.Step.RELAY, phone.next(0, false, 1_000));
        assertEquals("and the phone as well", Fallback.Step.GIVE_UP, phone.next(0, true, 2_000));
    }

    @Test
    public void onlyTheTvIsRefused() {
        assertEquals(Fallback.Step.RELAY, phone.next(0, false, 1_000));
        assertEquals("later the link runs out", Fallback.Step.FRESH, phone.next(300_000, true, 300_000));
    }

    @Test
    public void noEndlessReloading() {
        int fresh = 0;
        while (phone.next(5_000, false, 5_000) == Fallback.Step.FRESH) fresh++;
        assertEquals(3, fresh);
    }
}
