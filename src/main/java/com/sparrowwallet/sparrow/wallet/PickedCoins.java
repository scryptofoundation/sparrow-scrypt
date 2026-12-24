package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.wallet.BlockTransaction;
import com.sparrowwallet.drongo.wallet.BlockTransactionHashIndex;
import com.sparrowwallet.drongo.wallet.PresetUtxoSelector;
import com.sparrowwallet.drongo.wallet.Status;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * What becomes of a payment made from picked coins when one of them is excluded, or the status of the wallet's coins changes. Kept apart from the
 * Send screen, which carries it out.
 */
final class PickedCoins {
    private PickedCoins() {
    }

    /**
     * @param utxoSelector the coins to pay with from now on
     * @param sendMax whether to send all of them, or null to leave that as the user has set it
     */
    record Change(PresetUtxoSelector utxoSelector, Boolean sendMax) {
    }

    /** Remembers whether all of the coins are demanded, which a selector made from it after a change of the coins has to keep. */
    private static final class Selector extends PresetUtxoSelector {
        private final boolean requireAll;

        private Selector(Collection<BlockTransactionHashIndex> utxos, boolean requireAll) {
            super(utxos, false, requireAll);
            this.requireAll = requireAll;
        }
    }

    /** @param requireAll whether to pay only while all of the coins are available, rather than with those that are */
    static PresetUtxoSelector select(Collection<BlockTransactionHashIndex> utxos, boolean requireAll) {
        return new Selector(utxos, requireAll);
    }

    static Change exclude(PresetUtxoSelector existing, BlockTransactionHashIndex utxo, BlockTransaction replacedTransaction) {
        PresetUtxoSelector utxoSelector = copy(existing);
        //A coin may have confirmed since it was picked, and is then no longer equal to the picked one
        utxoSelector.getPresetUtxos().removeIf(picked -> isSameCoin(picked, utxo));
        utxoSelector.getExcludedUtxos().add(utxo);
        return new Change(utxoSelector, getSendMax(replacedTransaction));
    }

    static Change statusChanged(PresetUtxoSelector existing, List<BlockTransactionHashIndex> changedUtxos, BlockTransaction replacedTransaction) {
        PresetUtxoSelector utxoSelector = copy(existing);
        utxoSelector.getPresetUtxos().removeAll(getFrozen(existing, changedUtxos));
        return new Change(utxoSelector, getSendMax(replacedTransaction));
    }

    /** The picked coins which are frozen after the status of the given coins has changed. */
    static List<BlockTransactionHashIndex> getFrozen(PresetUtxoSelector existing, List<BlockTransactionHashIndex> changedUtxos) {
        return existing.getPresetUtxos().stream()
                .filter(utxo -> changedUtxos.stream().anyMatch(changed -> changed.getStatus() == Status.FROZEN && isSameCoin(changed, utxo))).toList();
    }

    //A payment keeps the amount and the Max button as the user has set them, and a replacement the amount of the transaction it replaces
    private static Boolean getSendMax(BlockTransaction replacedTransaction) {
        return replacedTransaction == null ? null : Boolean.FALSE;
    }

    /** Whether one of the coins is spent by the replaced transaction, so that a transaction spending them all replaces it. */
    static boolean containsCoinOf(BlockTransaction replacedTransaction, Collection<BlockTransactionHashIndex> utxos) {
        return replacedTransaction.getTransaction().getInputs().stream().anyMatch(input -> utxos.stream()
                .anyMatch(utxo -> utxo.getHash().equals(input.getOutpoint().getHash()) && utxo.getIndex() == input.getOutpoint().getIndex()));
    }

    private static PresetUtxoSelector copy(PresetUtxoSelector existing) {
        PresetUtxoSelector utxoSelector = select(new ArrayList<>(existing.getPresetUtxos()), existing instanceof Selector selector && selector.requireAll);
        utxoSelector.getExcludedUtxos().addAll(existing.getExcludedUtxos());
        return utxoSelector;
    }

    private static boolean isSameCoin(BlockTransactionHashIndex first, BlockTransactionHashIndex second) {
        return first.getHash().equals(second.getHash()) && first.getIndex() == second.getIndex();
    }
}
