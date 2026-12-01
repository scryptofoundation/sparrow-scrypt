package com.sparrowwallet.sparrow.control;

import com.sparrowwallet.sparrow.wallet.Entry;
import com.sparrowwallet.sparrow.wallet.HashIndexEntry;
import com.sparrowwallet.sparrow.wallet.StatusTransitions;

import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Which outputs a row's menu action in the UTXO and address tables applies to, apart from the table itself so that it can be tested. */
final class MenuUtxos {
    private MenuUtxos() {
    }

    /**
     * The selected outputs passing the filter where the selection includes the row, and otherwise the row alone, since a menu opened from the
     * keyboard is for the focused row whether or not it is selected.
     */
    static List<HashIndexEntry> getMenuUtxoEntries(List<Entry> selected, HashIndexEntry hashIndexEntry, Predicate<HashIndexEntry> filter) {
        List<HashIndexEntry> utxoEntries = selected.stream()
                .filter(e -> e instanceof HashIndexEntry)
                .map(e -> (HashIndexEntry)e)
                .filter(e -> e.getType().equals(HashIndexEntry.Type.OUTPUT) && filter.test(e))
                .collect(Collectors.toList());

        //The focused row stands in only where it passes the same filter, so a menu never acts on an output its filter leaves out
        return utxoEntries.contains(hashIndexEntry) ? utxoEntries : (filter.test(hashIndexEntry) ? List.of(hashIndexEntry) : List.of());
    }

    /** The filter of the Unfreeze action: only FROZEN moves back to no status, so a PROTECTED output (an inscription or runes) is never exposed */
    static boolean canUnfreeze(HashIndexEntry entry) {
        return !entry.getHashIndex().isSpent() && StatusTransitions.canUnfreeze(entry.getHashIndex().getStatus());
    }

    static boolean canFreeze(HashIndexEntry entry) {
        return !entry.getHashIndex().isSpent() && StatusTransitions.canFreeze(entry.getHashIndex().getStatus());
    }
}
