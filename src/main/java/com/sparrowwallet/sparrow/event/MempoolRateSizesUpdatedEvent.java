package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.sparrow.net.MempoolRateSize;

import java.util.Set;

public class MempoolRateSizesUpdatedEvent {
    private final Set<MempoolRateSize> mempoolRateSizes;
    private final Coin coin;

    public MempoolRateSizesUpdatedEvent(Set<MempoolRateSize> mempoolRateSizes, Coin coin) {
        this.mempoolRateSizes = mempoolRateSizes;
        this.coin = coin;
    }

    public Set<MempoolRateSize> getMempoolRateSizes() {
        return mempoolRateSizes;
    }

    /** The coin of the connection or task these came from: one app holds wallets of several coins, and one coin's
     * fees and mempool must never be applied to another's. */
    public Coin getCoin() {
        return coin;
    }
}
