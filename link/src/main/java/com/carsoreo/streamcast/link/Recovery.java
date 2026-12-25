package com.carsoreo.streamcast.link;

/** What the TV does when a stream stops with an error. */
public final class Recovery {

    public enum Problem {
        /** Paused or stalled for so long that the segment to go on with is gone. */
        BEHIND_LIVE,
        NETWORK,
        /** 401, 403, 404 or 410. */
        REFUSED,
        /** Something came, but no video: many sites answer a link that ran out with a page. */
        NOT_VIDEO,
        FORMAT,
        /** It could not begin: the format is wrong, or the app before still has the TV's only decoder. */
        DECODER,
        PROTECTED,
        OTHER
    }

    public enum Step { TO_LIVE, RETRY, ASK_PHONE, GIVE_UP }

    /** After so much playing in one go, earlier errors no longer count. */
    public static final long STEADY_MS = 20_000;
    private static final int MOST_RETRIES = 12;
    private static final int MOST_ASKS = 4;

    private int retries;
    private int asks;
    private int toLive;

    public static Problem ofStatus(int status) {
        return status == 401 || status == 403 || status == 404 || status == 410 ? Problem.REFUSED : Problem.NETWORK;
    }

    /**
     * @param playedMs how long this link has played
     * @param steadyMs how long it has played since the last error
     */
    public Step next(Problem problem, long playedMs, long steadyMs) {
        if (steadyMs >= STEADY_MS) retries = asks = toLive = 0;
        switch (problem) {
            case BEHIND_LIVE:
                return ++toLive <= 5 ? Step.TO_LIVE : Step.GIVE_UP;
            case NETWORK:
                return ++retries <= MOST_RETRIES ? Step.RETRY : Step.GIVE_UP;
            case REFUSED:
                return ++asks <= MOST_ASKS ? Step.ASK_PHONE : Step.GIVE_UP;
            case NOT_VIDEO:
                return playedMs > 0 && ++asks <= MOST_ASKS ? Step.ASK_PHONE : Step.GIVE_UP;
            case DECODER:
            case OTHER:
                return ++retries <= 2 ? Step.RETRY : Step.GIVE_UP;
            default:
                return Step.GIVE_UP;
        }
    }

    /** Before a retry: 1, 2, 4 and then 8 seconds, about a minute and a half in all. */
    public long waitMs() {
        return 1_000L << Math.min(Math.max(retries - 1, 0), 3);
    }

    /** A live stream that has fallen behind on its own, not by a pause or by going back. */
    public static boolean tooFarBehind(long behindMs, boolean onPurpose) {
        return !onPurpose && behindMs > 30_000;
    }
}
