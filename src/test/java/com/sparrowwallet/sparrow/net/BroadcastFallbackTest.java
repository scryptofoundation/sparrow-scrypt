package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Coin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class BroadcastFallbackTest {
    @Test
    public void litecoinFallsBackToMwebWhenRunning() {
        assertTrue(ElectrumServer.isMwebBroadcastFallback(Coin.LITECOIN, true));
    }

    @Test
    public void noFallbackWithoutMwebServer() {
        assertFalse(ElectrumServer.isMwebBroadcastFallback(Coin.LITECOIN, false));
    }

    /** With a proxy set, upstream posts a transaction to Bitcoin explorers first. None of them takes a transaction of these chains. */
    @Test
    public void noCoinsTransactionIsPostedToABitcoinExplorer() {
        for(Coin coin : Coin.values()) {
            for(com.sparrowwallet.drongo.Network network : com.sparrowwallet.drongo.Network.values()) {
                assertTrue(BroadcastSource.forChain(coin, network).isEmpty(), coin + " " + network);
            }
        }
    }

    @Test
    public void otherCoinsNeverFallBackToMweb() {
        for(Coin coin : Coin.values()) {
            if(coin != Coin.LITECOIN) {
                assertFalse(ElectrumServer.isMwebBroadcastFallback(coin, true), coin.name());
            }
        }
    }
}
