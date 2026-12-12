package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;

/**
 * Posted once the verified header chain has been rewound to a fork point and the connected server's headers adopted above it. Every open wallet
 * invalidates the cached status of the nodes the fork affects and refreshes, so that heights proven against a header that is no longer on the chain
 * are proven again.
 * <p>
 * This is dispatched on the thread that synced the headers - a wallet history thread as often as the header sync service - while it holds the sync
 * lock, so a handler must hop to the application thread itself rather than doing anything lengthy here.
 */
public class ChainReorgEvent {
    private final int forkHeight;
    private final Coin coin;

    public ChainReorgEvent(int forkHeight, Coin coin) {
        this.forkHeight = forkHeight;
        this.coin = coin;
    }

    public int getForkHeight() {
        return forkHeight;
    }

    /**
     * The coin whose header chain was rewound: that of the task that synced the headers, or of the connection they came from. Null where that
     * connection closed while the sync ran on a thread with no coin scope (the header sync service), the one case in which the poster cannot name it.
     */
    public Coin getCoin() {
        return coin;
    }
}
