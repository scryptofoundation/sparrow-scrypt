package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.wallet.*;
import com.sparrowwallet.sparrow.AppServices;
import com.sparrowwallet.sparrow.io.Config;
import com.sparrowwallet.sparrow.wallet.collectibles.CheckedTxoFilter;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Builds the Send screen's transaction off the UI thread. A worker thread has no coin of its own, and on mainnet the wallet's derivation
 * check asks for the coin, so the whole build runs under the coin the caller took from the wallet on the UI thread.
 */
final class WalletTransactionBuild {
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private WalletTransactionBuild() {
    }

    /**
     * @param coin the wallet's coin, read on the UI thread: a wallet with no coin of its own follows the focused one, which a worker cannot ask for
     * @param message receives what the build is doing, and an empty string when it has stopped
     */
    static WalletTransaction build(Coin coin, Wallet wallet, TransactionParameters params, BlockTransaction replacedTransaction, TxoFilter checkedFilter,
                                   Consumer<String> message) throws InsufficientFundsException {
        Coin previousCoin = Coin.beginScope(coin);
        try {
            return buildScoped(wallet, params, replacedTransaction, checkedFilter, message);
        } finally {
            Coin.endScope(previousCoin);
        }
    }

    private static WalletTransaction buildScoped(Wallet wallet, TransactionParameters params, BlockTransaction replacedTransaction, TxoFilter checkedFilter,
                                                 Consumer<String> message) throws InsufficientFundsException {
        try {
            return create(wallet, params, checkedFilter, message);
        } catch(InsufficientFundsException e) {
            if(e.getTargetValue() != null && replacedTransaction != null && wallet.isSafeToAddInputsOrOutputs(replacedTransaction)
                    && params.utxoSelectors().size() == 1 && params.utxoSelectors().getFirst() instanceof PresetUtxoSelector presetUtxoSelector) {
                //Creating RBF transaction - include additional UTXOs if available to pay desired fee
                List<TxoFilter> filters = new ArrayList<>(params.txoFilters());
                filters.add(presetUtxoSelector.asExcludeTxoFilter());
                List<OutputGroup> outputGroups = wallet.getGroupedUtxos(filters, params.feeRate(), AppServices.getMinimumRelayFeeRate(wallet.getCoin()), Config.get().isGroupByAddress())
                        .stream().filter(outputGroup -> outputGroup.getEffectiveValue() >= 0).collect(Collectors.toList());
                Collections.shuffle(outputGroups, SECURE_RANDOM);

                while(!outputGroups.isEmpty() && presetUtxoSelector.getPresetUtxos().stream().mapToLong(BlockTransactionHashIndex::getValue).sum() < e.getTargetValue()) {
                    OutputGroup outputGroup = outputGroups.removeFirst();
                    for(BlockTransactionHashIndex utxo : outputGroup.getUtxos()) {
                        presetUtxoSelector.getPresetUtxos().add(utxo);
                    }
                }

                return create(wallet, params, checkedFilter, message);
            }

            throw e;
        }
    }

    private static WalletTransaction create(Wallet wallet, TransactionParameters params, TxoFilter checkedFilter, Consumer<String> message) throws InsufficientFundsException {
        try {
            message.accept("Selecting UTXOs...");
            return CheckedTxoFilter.preferChecked(checkedFilter, params.txoFilters(), filters -> wallet.createWalletTransaction(withFilters(params, filters)));
        } finally {
            message.accept("");
        }
    }

    private static TransactionParameters withFilters(TransactionParameters p, List<TxoFilter> filters) {
        return new TransactionParameters(p.utxoSelectors(), filters, p.payments(), p.opReturns(), p.excludedChangeNodes(), p.feeRate(), p.longTermFeeRate(),
                p.minRelayFeeRate(), p.fee(), p.currentBlockHeight(), p.groupByAddress(), p.includeMempoolOutputs(), p.allowRbf(), p.feeEstimator());
    }
}
