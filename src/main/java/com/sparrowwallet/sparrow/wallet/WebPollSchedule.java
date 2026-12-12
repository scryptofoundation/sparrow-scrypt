package com.sparrowwallet.sparrow.wallet;

/**
 * When a wallet on a web (Esplora) server reads its whole history again. Such a server pushes nothing, so the wallet asks it again on a new
 * block, one request per address. A wallet of the coin in front does so on every block, as it always has. A wallet of a coin that is not in
 * front does so no more often than every few minutes, since nobody is looking at it and the public servers limit requests, and it catches up
 * at once when its coin comes to the front.
 * <p>
 * One read is made at a time. A public server may allow so few requests a minute that a read takes longer than a block does to come, and a
 * read started for each block would then queue behind the last without end. A block that comes during a read is taken up by the next block,
 * or by the coin coming to the front.
 * <p>
 * A server that has said it limits requests is polled no more often than once a minute, which is the time its count of requests runs over.
 * Two polls inside a minute, one for the coin coming to the front and one for the block that follows, or for two blocks close together, are
 * more than it allows, and the second stands still until the minute is out.
 * <p>
 * One per wallet form, asked on the application thread. It only says when to poll: the poll itself is the form's.
 */
final class WebPollSchedule {
    //A block of these chains comes every minute. In the background one poll in five is made, and never more than one for a block
    static final long BACKGROUND_INTERVAL_MILLIS = 5 * 60 * 1000;
    //A read that has not reported its end after this long is taken to have ended, so that one that was lost cannot stop every later poll
    static final long READ_TIMEOUT_MILLIS = 15 * 60 * 1000;
    //The least time between two polls of a server that has said it limits requests
    static final long LIMITED_INTERVAL_MILLIS = 60 * 1000;

    private boolean polled;
    private long lastPollMillis;
    //Whether a block has come that this wallet has not polled for
    private boolean behind;
    //Whether the wallet's whole history is being read now, and since when
    private boolean reading;
    private long readStartedMillis;

    /** A new block has come for the wallet's coin. Returns whether the wallet polls for it now. */
    boolean newBlock(boolean coinInFront, long nowMillis) {
        return newBlock(coinInFront, nowMillis, false);
    }

    /**
     * A new block has come for the wallet's coin. Returns whether the wallet polls for it now.
     *
     * @param limitedServer whether the wallet's server has said it limits requests
     */
    boolean newBlock(boolean coinInFront, long nowMillis, boolean limitedServer) {
        if(isReading(nowMillis) || isTooSoon(nowMillis, limitedServer)) {
            behind = true;
            return false;
        }

        if(coinInFront || !polled || nowMillis - lastPollMillis >= BACKGROUND_INTERVAL_MILLIS) {
            polled(nowMillis);
            return true;
        }

        behind = true;
        return false;
    }

    /** The wallet's coin has come to the front. Returns whether the wallet polls now, which it does where it skipped a block. */
    boolean cameToFront(long nowMillis) {
        return cameToFront(nowMillis, false);
    }

    /**
     * The wallet's coin has come to the front. Returns whether the wallet polls now, which it does where it skipped a block. Where it does not
     * because a read is being made or the server was polled too lately, the block it skipped is taken up by the next one.
     *
     * @param limitedServer whether the wallet's server has said it limits requests
     */
    boolean cameToFront(long nowMillis, boolean limitedServer) {
        if(behind && !isReading(nowMillis) && !isTooSoon(nowMillis, limitedServer)) {
            polled(nowMillis);
            return true;
        }

        return false;
    }

    //Whether the last poll of a server that limits requests was made too lately for another
    private boolean isTooSoon(long nowMillis, boolean limitedServer) {
        return limitedServer && polled && nowMillis - lastPollMillis < LIMITED_INTERVAL_MILLIS;
    }

    /** The wallet's history is being read in full, for a block or for any other reason, such as its coin connecting. */
    void polled(long nowMillis) {
        polled = true;
        lastPollMillis = nowMillis;
        behind = false;
    }

    /** A read of the wallet's whole history has started. */
    void readStarted(long nowMillis) {
        reading = true;
        readStartedMillis = nowMillis;
    }

    /** The read of the wallet's whole history has ended, however it ended. */
    void readFinished() {
        reading = false;
    }

    boolean isReading(long nowMillis) {
        return reading && nowMillis - readStartedMillis < READ_TIMEOUT_MILLIS;
    }
}
