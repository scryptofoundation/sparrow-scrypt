package com.sparrowwallet.sparrow;

import com.google.common.eventbus.EventBus;

public class EventManager {
    //Hands each event to a wallet's or a transaction's views as their own coin: see CoinScopedEventBus
    private static EventBus SINGLETON = new CoinScopedEventBus();

    private EventManager() {}

    public static EventBus get() {
        return SINGLETON;
    }
}
