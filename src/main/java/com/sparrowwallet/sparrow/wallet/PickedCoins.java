package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.wallet.BlockTransaction;
import com.sparrowwallet.drongo.wallet.BlockTransactionHashIndex;
import com.sparrowwallet.drongo.wallet.PresetUtxoSelector;
import com.sparrowwallet.drongo.wallet.Status;

import java.util.ArrayList;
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

    static Change exclude(PresetUtxoSelector existing, BlockTransactionHashIndex utxo, BlockTransaction replacedTransaction) {
        PresetUtxoSelector utxoSelector = copy(existing);
        utxoSelector.getPresetUtxos().remove(utxo);
        utxoSelector.getExcludedUtxos().add(utxo);
        return new Change(utxoSelector, replacedTransaction == null);
    }

    static Change statusChanged(PresetUtxoSelector existing, List<BlockTransactionHashIndex> changedUtxos, BlockTransaction replacedTransaction) {
        PresetUtxoSelector utxoSelector = copy(existing);
        utxoSelector.getPresetUtxos().removeAll(getFrozen(existing, changedUtxos));
        return new Change(utxoSelector, replacedTransaction == null);
    }

    /** The picked coins which are frozen after the status of the given coins has changed. */
    static List<BlockTransactionHashIndex> getFrozen(PresetUtxoSelector existing, List<BlockTransactionHashIndex> changedUtxos) {
        return existing.getPresetUtxos().stream()
                .filter(utxo -> changedUtxos.stream().anyMatch(changed -> changed.getStatus() == Status.FROZEN && isSameCoin(changed, utxo))).toList();
    }

    private static PresetUtxoSelector copy(PresetUtxoSelector existing) {
        return new PresetUtxoSelector(new ArrayList<>(existing.getPresetUtxos()), new ArrayList<>(existing.getExcludedUtxos()));
    }

    private static boolean isSameCoin(BlockTransactionHashIndex first, BlockTransactionHashIndex second) {
        return first.getHash().equals(second.getHash()) && first.getIndex() == second.getIndex();
    }
}
