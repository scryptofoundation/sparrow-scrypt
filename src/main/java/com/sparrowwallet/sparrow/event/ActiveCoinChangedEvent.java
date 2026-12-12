package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;

/**
 * Posted when focusing a wallet tab changes the active coin (one app, per-wallet coin).
 * Subscribers refresh the interface that depends on the coin. With a connection per coin nothing is reconnected: each coin with an open wallet
 * keeps its own. With that setting off the one connection follows the active coin.
 */
public class ActiveCoinChangedEvent {
    private final Coin coin;

    public ActiveCoinChangedEvent(Coin coin) {
        this.coin = coin;
    }

    public Coin getCoin() {
        return coin;
    }
}
