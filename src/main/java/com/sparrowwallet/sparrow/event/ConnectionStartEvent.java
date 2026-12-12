package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.sparrow.AppServices;

public class ConnectionStartEvent {
    private final String status;
    private final Coin coin;

    public ConnectionStartEvent(String serverAddress, Coin coin) {
        this.status = AppServices.isTorRunning() ? "Tor running, connecting to " + serverAddress + "..." : "Connecting to " + serverAddress + "...";
        this.coin = coin;
    }

    public String getStatus() {
        return status;
    }

    /** The coin whose server is being connected to. */
    public Coin getCoin() {
        return coin;
    }
}
