package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The connection state of each coin, taken from the connection events, each of which names the coin of the connection it is about. A coin no
 * event has named is not connected. An event that names no coin changes nothing: it is not known whose connection it is about, and marking the
 * focused coin would be a guess.
 */
public class CoinConnectionStates {
    private final Map<Coin, CoinConnectionState> states = new ConcurrentHashMap<>();

    public CoinConnectionState get(Coin coin) {
        CoinConnectionState state = coin == null ? null : states.get(coin);
        return state == null ? CoinConnectionState.NOT_CONNECTED : state;
    }

    public boolean isConnected(Coin coin) {
        return get(coin) == CoinConnectionState.CONNECTED;
    }

    public void connecting(Coin coin) {
        set(coin, CoinConnectionState.CONNECTING);
    }

    public void connected(Coin coin) {
        set(coin, CoinConnectionState.CONNECTED);
    }

    public void failed(Coin coin) {
        set(coin, CoinConnectionState.FAILED);
    }

    /**
     * The coin's connection was closed. A connection that fails is closed as part of failing, and that closing is reported after the failure,
     * so a coin whose last attempt failed stays failed here. It is the next attempt, or giving up on the coin, that ends a failure.
     */
    public void disconnected(Coin coin) {
        if(coin != null) {
            states.compute(coin, (c, state) -> afterDisconnection(state));
        }
    }

    static CoinConnectionState afterDisconnection(CoinConnectionState state) {
        return state == CoinConnectionState.FAILED ? CoinConnectionState.FAILED : CoinConnectionState.NOT_CONNECTED;
    }

    /** Nothing is connected or being tried for the coin any longer: its connection was given up for another coin's. */
    public void abandoned(Coin coin) {
        set(coin, CoinConnectionState.NOT_CONNECTED);
    }

    /** The user has taken the app offline, which is one switch for every coin: nothing is connected, and no failure is being retried. */
    public void offline() {
        states.clear();
    }

    private void set(Coin coin, CoinConnectionState state) {
        if(coin != null) {
            states.put(coin, state);
        }
    }
}
