package com.sparrowwallet.sparrow;

/**
 * What the connection of one coin is doing. Whether the app is meant to be online at all is one switch for every coin and is not said here.
 */
public enum CoinConnectionState {
    /** No connection is open or being made for the coin. */
    NOT_CONNECTED,
    /** A connection to the coin's server is being made. */
    CONNECTING,
    /** The coin's server is connected. */
    CONNECTED,
    /** The last attempt to connect to the coin's server failed, and nothing has been tried since. */
    FAILED
}
