package com.sparrowwallet.sparrow.net;

/**
 * Stands in for the connection service in tests that put a fake server behind ElectrumServer: registers the connection state of the coin the
 * test thread acts for, as connecting does, and returns it. What a test sets on it is then what ElectrumServer finds for that coin.
 * <p>
 * The states of other coins are forgotten first. The registry holds several coins at once, and what an earlier test registered for another
 * coin must not be found by this one.
 */
final class TestConnection {
    private TestConnection() {
    }

    static CoinConnection get() {
        com.sparrowwallet.drongo.Coin coin = CoinConnections.currentCoin();
        CoinConnections.retainOnly(coin);
        return CoinConnections.open(coin);
    }
}
