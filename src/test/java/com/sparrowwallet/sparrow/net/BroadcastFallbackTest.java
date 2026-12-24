package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.protocol.Transaction;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class BroadcastFallbackTest {
    private static final String INPUT = "01" + "11".repeat(32) + "00000000" + "00" + "ffffffff";
    private static final String OUTPUT = "01" + "e803000000000000" + "160014" + "22".repeat(20);
    private static final String PEG_IN_OUTPUT = "01" + "e803000000000000" + "225920" + "33".repeat(32);
    private static final String WITNESS = "0101aa";
    private static final String MWEB_DATA = "01" + "44".repeat(40);

    private static final Transaction LEGACY = parse(INPUT + OUTPUT);
    private static final Transaction ORDINARY = parse("0001" + INPUT + OUTPUT + WITNESS);
    private static final Transaction INTO_MWEB = parse("0009" + INPUT + PEG_IN_OUTPUT + WITNESS + MWEB_DATA);
    /** Within MWEB and out of it: what is paid out stands in the MWEB data. */
    private static final Transaction FROM_MWEB = parse("0008" + "00" + "00" + MWEB_DATA);

    private static Transaction parse(String body) {
        return new Transaction(Utils.hexToBytes("02000000" + body + "00000000"));
    }

    private static final Sha256Hash TAKEN = Sha256Hash.wrap("66".repeat(32));
    private static final IllegalStateException REFUSED = new IllegalStateException("min relay fee not met");

    private int mwebClientCalls;

    private Sha256Hash broadcastAfterRefusal(Coin coin, Transaction transaction) throws ServerException {
        return ElectrumServer.broadcastAfterError(coin, transaction, REFUSED, given -> {
            assertSame(transaction, given);
            mwebClientCalls++;
            return TAKEN;
        });
    }

    @Test
    public void ordinaryTransactionIsNeverGivenToTheMwebClient() {
        for(Transaction transaction : List.of(LEGACY, ORDINARY)) {
            ServerException refusal = assertThrows(ServerException.class, () -> broadcastAfterRefusal(Coin.LITECOIN, transaction));
            assertEquals(REFUSED.getMessage(), refusal.getMessage());
        }
        assertEquals(0, mwebClientCalls);
    }

    @Test
    public void transactionWithMwebDataIsGivenToTheMwebClientOnce() throws Exception {
        //As the wallet holds it, with its id on an input of its own
        Transaction withId = parse("0008" + "00" + "00" + MWEB_DATA);
        withId.setMwebTxId(Sha256Hash.wrap("55".repeat(32)));
        List<Transaction> transactions = List.of(INTO_MWEB, FROM_MWEB, withId);
        for(Transaction transaction : transactions) {
            assertEquals(TAKEN, broadcastAfterRefusal(Coin.LITECOIN, transaction));
        }
        assertEquals(transactions.size(), mwebClientCalls);
    }

    /** What is told of it is chosen by the words of the error. */
    @Test
    public void failureWithMwebDataDoesNotReadLikeARefusal() {
        ServerException notRunning = assertThrows(ServerException.class, () -> ElectrumServer.broadcastAfterError(Coin.LITECOIN, INTO_MWEB, REFUSED, null));
        assertEquals(ElectrumServer.MWEB_NOT_CONFIRMED, notRunning.getMessage());
        assertSame(REFUSED, notRunning.getCause());

        IllegalStateException clientError = new IllegalStateException("mempool min fee not met");
        ServerException failed = assertThrows(ServerException.class, () -> ElectrumServer.broadcastAfterError(Coin.LITECOIN, FROM_MWEB, REFUSED, given -> {
            throw clientError;
        }));
        assertEquals(ElectrumServer.MWEB_NOT_CONFIRMED, failed.getMessage());
        assertSame(clientError, failed.getCause());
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
                assertEquals(REFUSED.getMessage(), assertThrows(ServerException.class, () -> broadcastAfterRefusal(coin, INTO_MWEB), coin.name()).getMessage());
            }
        }
    }
}
