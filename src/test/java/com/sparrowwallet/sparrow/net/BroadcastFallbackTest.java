package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.protocol.Transaction;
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

    /**
     * Litecoin Core 24 names a transaction that has only MWEB parts by the hash of its whole MWEB transaction, earlier versions
     * by the hash of its first kernel. The ids are from a peg-out a 24.0.1-rc1 regtest node took through an Electrum server.
     */
    @Test
    public void mwebTransactionKeepsItsIdWhenTheServerNamesItOtherwise() throws ServerException {
        Sha256Hash kernelId = Sha256Hash.wrap("68544cf479b505794c297c9f78af39dd472b02e908f2e46a5796915793e7e2b8");
        Sha256Hash nodeId = Sha256Hash.wrap("b924b99bd7bc4d0023125008baabe992b9db56d1d256390de440866a0b777703");
        Transaction transaction = new Transaction();
        transaction.setMwebTxId(kernelId);

        assertEquals(kernelId, ElectrumServer.getBroadcastTxid(transaction, nodeId));
        assertEquals(kernelId, ElectrumServer.getBroadcastTxid(transaction, kernelId));
    }

    @Test
    public void otherTransactionsMustComeBackUnderTheirOwnId() throws ServerException {
        Transaction transaction = new Transaction();
        Sha256Hash otherId = Sha256Hash.wrap("b924b99bd7bc4d0023125008baabe992b9db56d1d256390de440866a0b777703");

        assertEquals(transaction.getTxId(), ElectrumServer.getBroadcastTxid(transaction, transaction.getTxId()));
        assertThrows(ServerException.class, () -> ElectrumServer.getBroadcastTxid(transaction, otherId));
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
