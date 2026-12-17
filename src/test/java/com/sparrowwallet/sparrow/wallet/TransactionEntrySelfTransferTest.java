package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.protocol.Script;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.protocol.Transaction;
import com.sparrowwallet.drongo.wallet.BlockTransaction;
import com.sparrowwallet.drongo.wallet.BlockTransactionHashIndex;
import com.sparrowwallet.drongo.wallet.Wallet;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

/**
 * A payment from a wallet to one of its own addresses is a transfer within the wallet: its value in the transactions table is the fee alone, so
 * the row says what moved. Seen 2026-12-15: 1 DOGE sent to the wallet's own receive address showed as a bare -0.18995086.
 */
public class TransactionEntrySelfTransferTest {
    private static final Sha256Hash FUNDING = Sha256Hash.wrap("0000000000000000000000000000000000000000000000000000000000000001");
    private static final Sha256Hash SPEND = Sha256Hash.wrap("0000000000000000000000000000000000000000000000000000000000000002");
    private static final int HEIGHT = 100;

    private static Wallet wallet() {
        Wallet wallet = new Wallet("Transfers");
        wallet.setStoredBlockHeight(200);
        return wallet;
    }

    /** A transaction spending the given number of coins of the funding transaction and paying the given amounts. */
    private static BlockTransaction spend(int inputs, long... outputs) {
        Transaction transaction = new Transaction();
        for(int i = 0; i < inputs; i++) {
            transaction.addInput(FUNDING, i, new Script(new byte[0]));
        }
        for(long value : outputs) {
            transaction.addOutput(value, new Script(new byte[] {0x51}));
        }

        return new BlockTransaction(SPEND, HEIGHT, null, null, transaction);
    }

    /** One of the wallet's coins of the funding transaction, spent by the transaction above. */
    private static BlockTransactionHashIndex spentCoin(int index, long value) {
        return new BlockTransactionHashIndex(FUNDING, HEIGHT - 1, null, null, index, value, new BlockTransactionHashIndex(SPEND, HEIGHT, null, null, index, value));
    }

    private static BlockTransactionHashIndex paid(int index, long value) {
        return new BlockTransactionHashIndex(SPEND, HEIGHT, null, null, index, value);
    }

    @Test
    public void paymentToTheWalletsOwnReceiveAddressIsATransferOfThatAmount() {
        //200 DOGE spent: 1 DOGE to the wallet's own receive address, the change back, the rest is the fee
        BlockTransaction transaction = spend(1, 100_000_000L, 19_881_004_914L);
        Map<BlockTransactionHashIndex, KeyPurpose> received = new TreeMap<>(Map.of(paid(0, 100_000_000L), KeyPurpose.RECEIVE, paid(1, 19_881_004_914L), KeyPurpose.CHANGE));
        Map<BlockTransactionHashIndex, KeyPurpose> spent = new TreeMap<>(Map.of(spentCoin(0, 20_000_000_000L), KeyPurpose.RECEIVE));

        TransactionEntry entry = new TransactionEntry(wallet(), transaction, received, spent);
        Assertions.assertEquals(-18_995_086L, entry.getValue());
        Assertions.assertEquals(100_000_000L, entry.getSelfTransferValue());
    }

    @Test
    public void transferPaidOnlyToChangeAddressesMovedAllOfIt() {
        BlockTransaction transaction = spend(2, 49_500L);
        Map<BlockTransactionHashIndex, KeyPurpose> received = new TreeMap<>(Map.of(paid(0, 49_500L), KeyPurpose.CHANGE));
        Map<BlockTransactionHashIndex, KeyPurpose> spent = new TreeMap<>(Map.of(spentCoin(0, 30_000L), KeyPurpose.RECEIVE, spentCoin(1, 20_000L), KeyPurpose.CHANGE));

        Assertions.assertEquals(49_500L, new TransactionEntry(wallet(), transaction, received, spent).getSelfTransferValue());
    }

    @Test
    public void paymentToSomeoneElseIsNotATransfer() {
        //the second output is not the wallet's
        BlockTransaction transaction = spend(1, 100_000L, 30_000L);
        Map<BlockTransactionHashIndex, KeyPurpose> received = new TreeMap<>(Map.of(paid(0, 100_000L), KeyPurpose.CHANGE));
        Map<BlockTransactionHashIndex, KeyPurpose> spent = new TreeMap<>(Map.of(spentCoin(0, 140_000L), KeyPurpose.RECEIVE));

        Assertions.assertNull(new TransactionEntry(wallet(), transaction, received, spent).getSelfTransferValue());
    }

    @Test
    public void transactionSpendingSomeoneElsesCoinToTheWalletIsNotATransfer() {
        //two inputs, only one of them the wallet's
        BlockTransaction transaction = spend(2, 100_000L);
        Map<BlockTransactionHashIndex, KeyPurpose> received = new TreeMap<>(Map.of(paid(0, 100_000L), KeyPurpose.RECEIVE));
        Map<BlockTransactionHashIndex, KeyPurpose> spent = new TreeMap<>(Map.of(spentCoin(0, 60_000L), KeyPurpose.RECEIVE));

        Assertions.assertNull(new TransactionEntry(wallet(), transaction, received, spent).getSelfTransferValue());
    }

    @Test
    public void receivedPaymentIsNotATransfer() {
        BlockTransaction transaction = spend(1, 100_000L);
        Map<BlockTransactionHashIndex, KeyPurpose> received = new TreeMap<>(Map.of(paid(0, 100_000L), KeyPurpose.RECEIVE));

        Assertions.assertNull(new TransactionEntry(wallet(), transaction, received, new TreeMap<>()).getSelfTransferValue());
    }

    @Test
    public void theNoteSaysWhatMoved() {
        Assertions.assertEquals("Transfer to yourself: 1 DOGE moved", TransactionEntry.selfTransferNote("1 DOGE"));
        //amounts hidden
        Assertions.assertEquals("Transfer to yourself", TransactionEntry.selfTransferNote(null));
    }
}
