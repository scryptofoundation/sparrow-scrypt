package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;

/**
 * Used to notify the bwt has shut down.
 * Note this extends from DisconnectionEvent, which is the more general event fired on any type of disconnection.
 */
public class BwtShutdownEvent extends DisconnectionEvent {
    public BwtShutdownEvent(Coin coin) {
        super(coin);
    }
}
