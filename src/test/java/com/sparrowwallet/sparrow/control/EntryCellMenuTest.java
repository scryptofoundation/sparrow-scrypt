package com.sparrowwallet.sparrow.control;

import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.wallet.BlockTransactionHashIndex;
import com.sparrowwallet.drongo.wallet.Status;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.wallet.Entry;
import com.sparrowwallet.sparrow.wallet.HashIndexEntry;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;

/**
 * The outputs a freeze or unfreeze from a row's menu acts on. Upstream's menu falls back to the focused row whatever the filter; here the row
 * stands in only where it passes, so an unfreeze opened on a PROTECTED output (an inscription or runes) changes nothing.
 */
public class EntryCellMenuTest {
    private static HashIndexEntry output(Wallet wallet, int index, Status status) {
        BlockTransactionHashIndex ref = new BlockTransactionHashIndex(Sha256Hash.ZERO_HASH, 100, new Date(), 0L, index, 10_000);
        ref.setStatus(status);
        return new HashIndexEntry(wallet, ref, HashIndexEntry.Type.OUTPUT, KeyPurpose.RECEIVE);
    }

    @Test
    public void anUnfreezeOnAFocusedProtectedOutputChangesNothing() {
        Wallet wallet = new Wallet();
        HashIndexEntry protectedOutput = output(wallet, 0, Status.PROTECTED);
        HashIndexEntry frozen = output(wallet, 1, Status.FROZEN);

        Assertions.assertEquals(List.of(), MenuUtxos.getMenuUtxoEntries(List.<Entry>of(), protectedOutput, MenuUtxos::canUnfreeze));
        Assertions.assertEquals(List.of(), MenuUtxos.getMenuUtxoEntries(List.<Entry>of(frozen), protectedOutput, MenuUtxos::canUnfreeze));
        Assertions.assertEquals(List.of(frozen), MenuUtxos.getMenuUtxoEntries(List.<Entry>of(protectedOutput, frozen), frozen, MenuUtxos::canUnfreeze));
        Assertions.assertEquals(List.of(frozen), MenuUtxos.getMenuUtxoEntries(List.<Entry>of(), frozen, MenuUtxos::canUnfreeze));
    }

    @Test
    public void aFreezeLeavesAProtectedOutputAsItIs() {
        Wallet wallet = new Wallet();
        HashIndexEntry protectedOutput = output(wallet, 0, Status.PROTECTED);
        HashIndexEntry open = output(wallet, 1, null);

        Assertions.assertEquals(List.of(), MenuUtxos.getMenuUtxoEntries(List.<Entry>of(), protectedOutput, MenuUtxos::canFreeze));
        Assertions.assertEquals(List.of(open), MenuUtxos.getMenuUtxoEntries(List.<Entry>of(protectedOutput, open), open, MenuUtxos::canFreeze));
    }
}
