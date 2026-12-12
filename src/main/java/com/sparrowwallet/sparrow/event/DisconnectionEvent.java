package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;

/**
 * Signals that the server has been disconnected from.
 */
public class DisconnectionEvent {
    private final Coin coin;

    public DisconnectionEvent(Coin coin) {
        this.coin = coin;
    }

    /**
     * The coin of the connection that was closed, taken from that connection before it is forgotten. Null where no connection was ever made:
     * the app starting offline, or a connection service cancelled before its first start.
     */
    public Coin getCoin() {
        return coin;
    }
}
