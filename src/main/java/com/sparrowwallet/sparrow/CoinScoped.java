package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;

import java.util.function.Supplier;

/**
 * A subscriber to the app's events that is of one coin: a view of a wallet, or of a transaction. The event bus hands it each event inside
 * that coin's scope, so what it words or reads while handling the event is its own coin's whatever coin is in front.
 */
public interface CoinScoped {
    /** The coin this subscriber handles events as, or null to handle them as the poster stands (a view not yet given its wallet). */
    Coin getEventCoin();

    /**
     * Runs the work as the given coin, for what reaches a view by another way than the event bus: a service's or a timer's call back. With no
     * coin the work is run as the caller stands.
     */
    static void inScope(Coin coin, Runnable work) {
        if(coin == null) {
            work.run();
            return;
        }

        Coin previous = Coin.beginScope(coin);
        try {
            work.run();
        } finally {
            Coin.endScope(previous);
        }
    }

    /**
     * Runs the work outside any coin scope of this thread, and puts the scope back afterwards. For what waits on the user: a dialog runs a
     * loop of its own that serves every window, and opened from a view's handler that loop would otherwise run the whole interface as that
     * view's coin for as long as the dialog is up.
     */
    static <T> T outsideScope(Supplier<T> work) {
        Coin scoped = Coin.getScoped();
        if(scoped == null) {
            return work.get();
        }

        Coin.endScope(null);
        try {
            return work.get();
        } finally {
            Coin.beginScope(scoped);
        }
    }
}
