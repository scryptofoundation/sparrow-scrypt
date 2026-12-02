package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.Script;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.protocol.Transaction;
import com.sparrowwallet.drongo.wallet.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The Send screen builds its transaction on a worker thread, which has no coin of its own. On mainnet the wallet's derivation check asks
 * for the coin on the way to the wallet's outputs, so without a scope the build threw and Create Transaction stayed greyed out.
 */
public class WalletTransactionBuildTest {
    private static final int FUNDING_HEIGHT = 800000;

    @AfterEach
    public void resetScoping() {
        Coin.setStrictScoping(false);
        Coin.setForegroundThread(null);
        Coin.set(Coin.LITECOIN);
    }

    @Test
    public void buildsOnAWorkerThreadThatHasNoCoinOfItsOwn() throws Exception {
        assertEquals(Network.MAINNET, Network.get(), "only mainnet asks for the coin in the wallet's derivation check");

        Wallet wallet = fundedWallet();
        WalletNode addressNode = wallet.getNode(KeyPurpose.RECEIVE).getChildren().iterator().next();
        TransactionParameters params = new TransactionParameters(List.of(new PriorityUtxoSelector(FUNDING_HEIGHT + 6)), Collections.emptyList(),
                List.of(new Payment(wallet.getAddress(addressNode), "test", 500_000L, false)), Collections.emptyList(),
                Collections.emptySet(), 10.0d, 1.0d, 1.0d, null, FUNDING_HEIGHT + 6, false, false, true, (w, utxos, outputs, rate, standardFee) -> standardFee);
        //As the Send screen does on the UI thread: this wallet has no coin of its own, so it follows the focused one
        Coin coin = wallet.getCoin();

        Coin.setForegroundThread(Thread.currentThread());
        Coin.setStrictScoping(true);

        AtomicReference<WalletTransaction> built = new AtomicReference<>();
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicReference<Coin> leftBehind = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                built.set(WalletTransactionBuild.build(coin, wallet, params, null, null, message -> {}));
            } catch(Throwable t) {
                thrown.set(t);
            }
            leftBehind.set(Coin.getScoped());
        }, "send-build-test");
        worker.start();
        worker.join();

        assertNull(thrown.get(), "the build must run under the wallet's coin");
        assertNotNull(built.get());
        assertEquals(1, built.get().getSelectedUtxos().size());
        assertNull(leftBehind.get(), "the scope must not outlive the build: a pooled thread would carry it into the next task");
    }

    private static Wallet fundedWallet() throws MnemonicException {
        Wallet wallet = new Wallet("test");
        wallet.setPolicyType(PolicyType.SINGLE_HD);
        wallet.setScriptType(ScriptType.P2WPKH);
        DeterministicSeed seed = new DeterministicSeed(Utils.hexToBytes(String.format("%032x", 1)), "", 0);
        Keystore keystore = Keystore.fromSeed(seed, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation());
        wallet.getKeystores().add(keystore);
        wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, ScriptType.P2WPKH, wallet.getKeystores(), null));
        wallet.setStoredBlockHeight(FUNDING_HEIGHT + 6);
        wallet.getNode(KeyPurpose.RECEIVE).fillToIndex(0);

        WalletNode addressNode = wallet.getNode(KeyPurpose.RECEIVE).getChildren().iterator().next();
        Transaction funding = new Transaction();
        funding.addInput(Sha256Hash.ZERO_HASH, 0, new Script(new byte[0]));
        funding.addOutput(1_000_000L, wallet.getAddress(addressNode));
        wallet.updateTransactions(Map.of(funding.getTxId(), new BlockTransaction(funding.getTxId(), FUNDING_HEIGHT, new Date(), 0L, funding)));
        addressNode.getTransactionOutputs().add(new BlockTransactionHashIndex(funding.getTxId(), FUNDING_HEIGHT, new Date(), 0L, 0, 1_000_000L));

        return wallet;
    }
}
