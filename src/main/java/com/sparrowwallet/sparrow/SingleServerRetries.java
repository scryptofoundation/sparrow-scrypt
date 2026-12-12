package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.sparrow.event.WalletHistoryFinishedEvent;
import com.sparrowwallet.sparrow.event.WalletHistoryWaitingEvent;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The failures in a row of each coin whose one public server is being tried again, by which the wait before the next attempt grows
 * (ConnectionPolicy.singleServerRetrySecs). A failure is a connection that could not be made, or a wallet's history that could not be
 * loaded over one that was.
 * <p>
 * The count starts again once the server has answered: a wallet's history has loaded from it, or its connection has lasted to the next
 * ping. Not on connecting alone. A server that limits requests answers the connection and then refuses the history loads that follow, and
 * the count would start again each time, with every wallet of the coin read again a few seconds later.
 */
final class SingleServerRetries {
    private final Map<Coin, Integer> failures = new ConcurrentHashMap<>();
    //The coins whose present connection has had a failed history load counted. Several wallets failing on one connection count once
    private final Set<Coin> historyFailureCounted = ConcurrentHashMap.newKeySet();

    /** The coin's connection to its one public server failed. Returns the seconds to wait before it is tried again. */
    int connectionFailed(Coin coin) {
        return ConnectionPolicy.singleServerRetrySecs(failures.merge(coin, 1, Integer::sum));
    }

    /**
     * A wallet's history could not be loaded from the coin's one public server. Returns the seconds to wait before the coin is connected
     * again, which is the same for every wallet that fails on the same connection.
     */
    int historyFailed(Coin coin) {
        if(historyFailureCounted.add(coin)) {
            return connectionFailed(coin);
        }

        return ConnectionPolicy.singleServerRetrySecs(failures.getOrDefault(coin, 1));
    }

    /** The coin has a new connection, whose first failed history load is counted. The count of failures stands. */
    void connected(Coin coin) {
        historyFailureCounted.remove(coin);
    }

    /** The coin's server has answered, or the coin has changed to another server: its next failure is the first again. */
    void reset(Coin coin) {
        failures.remove(coin);
    }

    /** The coin is no longer to be connected. */
    void retired(Coin coin) {
        failures.remove(coin);
        historyFailureCounted.remove(coin);
    }

    /** Whether the coin's one public server is being tried again after a failure. */
    boolean isRetrying(Coin coin) {
        return failures.containsKey(coin);
    }

    /**
     * Whether a finished history load is an answer from the wallet's server. A wallet that is only waiting for its coin's connection is told
     * with an event of the same kind, and has been answered nothing.
     */
    static boolean isAnswer(WalletHistoryFinishedEvent event) {
        return !(event instanceof WalletHistoryWaitingEvent) && event.getWallet() != null && event.getWallet().getCoin() != null;
    }
}
