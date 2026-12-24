package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.address.Address;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.Script;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.protocol.Transaction;
import com.sparrowwallet.drongo.protocol.TransactionInput;
import com.sparrowwallet.drongo.protocol.TransactionOutput;
import com.sparrowwallet.drongo.wallet.*;
import com.sparrowwallet.sparrow.event.WalletUtxoStatusChangedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Payments from picked coins, built by the code the Send screen uses. The Send screen itself needs a window: what it does with a change of the
 * coins is only PickedCoins.Change, which is applied here to the user's payment as the screen does. A throwaway wallet, no network.
 */
public class PickedCoinsTest {
    private static final int HEIGHT = 800000;
    private static final int TIP = HEIGHT + 100;
    private static final long COIN = 100_000_000L;
    private static final long TYPED = COIN;

    private Wallet wallet;
    private Address recipient;
    private BlockTransactionHashIndex one;
    private BlockTransactionHashIndex two;
    private BlockTransactionHashIndex three;

    @BeforeEach
    public void setUp() throws Exception {
        wallet = wallet(1);
        recipient = wallet(2).getNode(KeyPurpose.RECEIVE).getChildren().iterator().next().getAddress();
        one = fund(0, COIN, HEIGHT);
        two = fund(1, 2 * COIN, HEIGHT);
        three = fund(2, 3 * COIN, HEIGHT);
    }

    private static Wallet wallet(int seedNumber) throws Exception {
        Wallet wallet = new Wallet("picked");
        wallet.setCoin(Coin.LITECOIN);
        wallet.setPolicyType(PolicyType.SINGLE_HD);
        wallet.setScriptType(ScriptType.P2WPKH);
        DeterministicSeed seed = new DeterministicSeed(Utils.hexToBytes(String.format("%032x", seedNumber)), "", 0);
        wallet.getKeystores().add(Keystore.fromSeed(seed, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation()));
        wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, ScriptType.P2WPKH, wallet.getKeystores(), null));
        wallet.setStoredBlockHeight(TIP);
        wallet.getNode(KeyPurpose.RECEIVE).fillToIndex(3);
        wallet.getNode(KeyPurpose.CHANGE).fillToIndex(3);
        return wallet;
    }

    private WalletNode node(int index) {
        return wallet.getNode(KeyPurpose.RECEIVE).getChildren().stream().filter(node -> node.getIndex() == index).findFirst().orElseThrow();
    }

    /** A coin of its own transaction on the receive address at the index. */
    private BlockTransactionHashIndex fund(int index, long value, int height) {
        Transaction funding = new Transaction();
        funding.addInput(Sha256Hash.ZERO_HASH, index, new Script(new byte[0]));
        funding.addOutput(value, node(index).getAddress());
        return receive(index, funding, value, height);
    }

    private BlockTransactionHashIndex receive(int index, Transaction funding, long value, int height) {
        wallet.updateTransactions(Map.of(funding.getTxId(), new BlockTransaction(funding.getTxId(), height, new Date(), 0L, funding)));
        BlockTransactionHashIndex coin = new BlockTransactionHashIndex(funding.getTxId(), height, new Date(), 0L, 0, value);
        node(index).getTransactionOutputs().removeIf(existing -> existing.getHash().equals(coin.getHash()));
        node(index).getTransactionOutputs().add(coin);
        return coin;
    }

    private static PresetUtxoSelector pick(BlockTransactionHashIndex... coins) {
        return new PresetUtxoSelector(new ArrayList<>(List.of(coins)), false, false);
    }

    /** Whether Max is on after the change, where the user had left it at the given state. */
    private static boolean sendMax(PickedCoins.Change change, boolean userSendMax) {
        return change.sendMax() == null ? userSendMax : change.sendMax();
    }

    private WalletTransaction build(PickedCoins.Change change, long typedAmount, boolean userSendMax) throws InsufficientFundsException {
        return build(change, typedAmount, userSendMax, null);
    }

    private WalletTransaction build(PickedCoins.Change change, long typedAmount, boolean userSendMax, BlockTransaction replaced) throws InsufficientFundsException {
        boolean sendMax = sendMax(change, userSendMax);
        Payment payment = new Payment(recipient, "test", sendMax ? 1000L : typedAmount, sendMax);
        TransactionParameters params = new TransactionParameters(List.of(change.utxoSelector()), List.of(new SpentTxoFilter(replaced == null ? null : replaced.getHash()), new FrozenTxoFilter()),
                List.of(payment), Collections.emptyList(), Collections.emptySet(), 10.0d, 1.0d, 1.0d, null, TIP, false, true, true,
                (w, utxos, outputs, rate, standardFee) -> standardFee);
        return WalletTransactionBuild.build(wallet.getCoin(), wallet, params, replaced, null, message -> {});
    }

    private static Set<String> coins(BlockTransactionHashIndex... coins) {
        return List.of(coins).stream().map(BlockTransactionHashIndex::toString).collect(Collectors.toSet());
    }

    private void assertPaysTyped(WalletTransaction transaction, BlockTransactionHashIndex... expectedCoins) {
        List<TransactionOutput> outputs = transaction.getTransaction().getOutputs();
        assertEquals(List.of(TYPED), outputs.stream().filter(output -> recipient.equals(output.getScript().getToAddress())).map(TransactionOutput::getValue).toList(),
                "the recipient does not get the typed amount");
        assertEquals(1, transaction.getChangeMap().size(), "no change comes back to the wallet");
        assertEquals(coins(expectedCoins), coins(transaction.getSelectedUtxos().keySet().toArray(new BlockTransactionHashIndex[0])));
    }

    /** What the other tests stand on. */
    @Test
    public void paysTheTypedAmountFromThePickedCoins() throws Exception {
        assertPaysTyped(build(new PickedCoins.Change(pick(two), null), TYPED, false), two);
    }

    @Test
    public void excludingAPickedCoinKeepsTheTypedAmount() throws Exception {
        PickedCoins.Change change = PickedCoins.exclude(pick(two, three), two, null);
        assertPaysTyped(build(change, TYPED, false), three);
    }

    @Test
    public void excludingACoinThatConfirmedAfterItWasPicked() throws Exception {
        BlockTransactionHashIndex unconfirmed = fund(3, 4 * COIN, 0);
        PresetUtxoSelector picked = pick(three, unconfirmed);
        Transaction funding = wallet.getWalletTransaction(unconfirmed.getHash()).getTransaction();
        BlockTransactionHashIndex confirmed = receive(3, funding, 4 * COIN, HEIGHT + 1);

        PickedCoins.Change change = PickedCoins.exclude(picked, confirmed, null);
        assertEquals(coins(three), coins(change.utxoSelector().getPresetUtxos().toArray(new BlockTransactionHashIndex[0])), "the excluded coin is still picked");
        assertPaysTyped(build(change, TYPED, false), three);
    }

    @Test
    public void freezingAForeignCoinKeepsTheTypedAmount() throws Exception {
        one.setStatus(Status.FROZEN);
        assertPaysTypedAfter(new WalletUtxoStatusChangedEvent(wallet, List.of(one)), two, three);
    }

    /** The collectibles check and a label import post the same event for the coins they free. */
    @Test
    public void freeingAForeignCoinKeepsTheTypedAmount() throws Exception {
        assertPaysTypedAfter(new WalletUtxoStatusChangedEvent(wallet, List.of(one)), two, three);
    }

    @Test
    public void freezingAPickedCoinKeepsTheTypedAmount() throws Exception {
        two.setStatus(Status.FROZEN);
        assertPaysTypedAfter(new WalletUtxoStatusChangedEvent(wallet, List.of(two)), three);
    }

    private void assertPaysTypedAfter(WalletUtxoStatusChangedEvent event, BlockTransactionHashIndex... allowedCoins) throws Exception {
        PickedCoins.Change change = PickedCoins.statusChanged(pick(two, three), event.getUtxos(), null);
        assertPaysTyped(build(change, TYPED, false), allowedCoins);
    }

    @Test
    public void tooFewPickedCoinsAreNotFilledUp() {
        PickedCoins.Change change = PickedCoins.exclude(pick(two, three), three, null);
        assertThrows(InsufficientFundsException.class, () -> build(change, 2 * COIN + COIN / 2, false));
    }

    @Test
    public void maxChosenByTheUserStaysAndFollowsTheCoins() throws Exception {
        PickedCoins.Change change = PickedCoins.exclude(pick(two, three), two, null);
        assertTrue(sendMax(change, true));
        WalletTransaction transaction = build(change, 0, true);
        assertEquals(coins(three), coins(transaction.getSelectedUtxos().keySet().toArray(new BlockTransactionHashIndex[0])));
        assertEquals(3 * COIN - transaction.getFee(), transaction.getPayments().getFirst().getAmount());
        assertTrue(transaction.getChangeMap().isEmpty());
    }

    /** An unconfirmed payment of the typed amount from the coin of 2. */
    private BlockTransaction firstPayment() {
        BlockTransaction first = spend(two, TYPED);
        two.setSpentBy(new BlockTransactionHashIndex(first.getHash(), 0, new Date(), 0L, 0, two.getValue()));
        return first;
    }

    private BlockTransaction spend(BlockTransactionHashIndex coin, long amount) {
        Transaction transaction = new Transaction();
        transaction.addInput(coin.getHash(), coin.getIndex(), new Script(new byte[0])).setSequenceNumber(TransactionInput.SEQUENCE_RBF_ENABLED);
        transaction.addOutput(amount, recipient);
        BlockTransaction blockTransaction = new BlockTransaction(transaction.getTxId(), 0, new Date(), coin.getValue() - amount, transaction);
        wallet.updateTransactions(Map.of(transaction.getTxId(), blockTransaction));
        return blockTransaction;
    }

    /** Either nothing is built, or it spends the coin of 2 again, so that only one of the two payments can go through. */
    private void assertNoSecondPayment(PickedCoins.Change change, BlockTransaction first) {
        try {
            WalletTransaction transaction = build(change, TYPED, false, first);
            assertTrue(coins(transaction.getSelectedUtxos().keySet().toArray(new BlockTransactionHashIndex[0])).contains(two.toString()),
                    "a second payment was built, which spends no coin of the first one");
        } catch(InsufficientFundsException | IllegalStateException e) {
            //nothing built
        }
    }

    @Test
    public void replacementWithoutTheFirstPaymentsCoinExcluded() {
        BlockTransaction first = firstPayment();
        assertNoSecondPayment(PickedCoins.exclude(pick(two, three), two, first), first);
    }

    @Test
    public void replacementOfTheOnlyPickedCoinExcluded() {
        BlockTransaction first = firstPayment();
        assertNoSecondPayment(PickedCoins.exclude(pick(two), two, first), first);
    }

    @Test
    public void replacementWithTheFirstPaymentsCoinFrozen() {
        BlockTransaction first = firstPayment();
        two.setStatus(Status.FROZEN);
        assertNoSecondPayment(PickedCoins.statusChanged(pick(two, three), List.of(two), first), first);
    }

    @Test
    public void replacementAfterTheCoinWentToAnotherPayment() {
        BlockTransaction first = firstPayment();
        PickedCoins.Change change = PickedCoins.statusChanged(new PresetUtxoSelector(new ArrayList<>(List.of(two, three)), false, true), List.of(one), first);

        BlockTransaction other = spend(two, TYPED - 1000);
        two.setSpentBy(new BlockTransactionHashIndex(other.getHash(), 0, new Date(), 0L, 0, two.getValue()));
        assertNoSecondPayment(change, first);
    }

    @Test
    public void replacementBuiltFromOtherCoinsOnly() {
        BlockTransaction first = firstPayment();
        assertNoSecondPayment(new PickedCoins.Change(pick(three), false), first);
    }

    @Test
    public void replacementKeepingTheFirstPaymentsCoinIsBuilt() throws Exception {
        BlockTransaction first = firstPayment();
        assertPaysTyped(build(PickedCoins.exclude(pick(two, three), three, first), TYPED, false, first), two);
        assertPaysTyped(build(PickedCoins.statusChanged(pick(two, three), List.of(one), first), TYPED, false, first), two, three);
    }

    /** The first payment's coin does not suffice, so another coin is added to it. */
    @Test
    public void replacementMayAddCoins() throws Exception {
        BlockTransaction first = firstPayment();
        one.setStatus(Status.FROZEN);
        WalletTransaction transaction = build(new PickedCoins.Change(pick(two), false), 4 * COIN, false, first);
        assertEquals(coins(two, three), coins(transaction.getSelectedUtxos().keySet().toArray(new BlockTransactionHashIndex[0])));
    }

    @Test
    public void secondPaymentIsRefusedWithItsReason() {
        BlockTransaction first = firstPayment();
        PresetUtxoSelector picked = pick(two, three);
        assertTrue(PickedCoins.containsCoinOf(first, picked.getPresetUtxos()));

        PickedCoins.Change change = PickedCoins.exclude(picked, two, first);
        assertFalse(PickedCoins.containsCoinOf(first, change.utxoSelector().getPresetUtxos()));
        assertEquals("This would be a second payment, not a higher fee for the first one. Keep at least one coin of the first payment.",
                assertThrows(SecondPaymentException.class, () -> build(change, TYPED, false, first)).getMessage());
    }

    /** Coins that are all demanded stay so when another coin changes, and an excluded coin is no longer demanded. */
    @Test
    public void demandForAllCoinsIsKept() throws Exception {
        BlockTransaction first = firstPayment();
        PickedCoins.Change change = PickedCoins.statusChanged(PickedCoins.select(new ArrayList<>(List.of(two, three)), true), List.of(one), first);
        assertPaysTyped(build(change, TYPED, false, first), two, three);

        three.setStatus(Status.FROZEN);
        assertThrows(InsufficientFundsException.class, () -> build(change, TYPED, false, first));
        assertPaysTyped(build(PickedCoins.exclude(change.utxoSelector(), three, first), TYPED, false, first), two);
    }
}
