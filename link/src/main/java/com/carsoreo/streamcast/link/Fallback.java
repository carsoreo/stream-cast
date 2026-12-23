package com.carsoreo.streamcast.link;

/** What the phone does when the TV says that a link was refused. */
public final class Fallback {

    public enum Step {
        /** Load the page again and send the new link. */
        FRESH,
        /** Pass the stream through the phone. */
        RELAY,
        GIVE_UP
    }

    /** A link this young has not run out: when it is refused, it is the TV that is refused. */
    static final long YOUNG_MS = 90_000;
    private static final int MOST_FRESH = 3;

    private int fresh;

    /** @param playedMs how long the TV has played the link, 0 when never */
    public Step next(long playedMs, boolean relayed, long linkAgeMs) {
        if (playedMs >= Recovery.STEADY_MS) fresh = 0;
        if (playedMs == 0 && !relayed && linkAgeMs < YOUNG_MS) return Step.RELAY;
        if (playedMs == 0 && relayed && fresh > 0) return Step.GIVE_UP;
        return ++fresh <= MOST_FRESH ? Step.FRESH : Step.GIVE_UP;
    }
}
