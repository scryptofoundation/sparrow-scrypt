package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.wallet.Wallet;

/**
 * A history load that could not ask because the connection was on another coin. The load has ended without an error and
 * is made again when the wallet's coin connects.
 */
public class WalletHistoryWaitingEvent extends WalletHistoryFinishedEvent {
    public WalletHistoryWaitingEvent(Wallet wallet) {
        super(wallet, "Waiting for the " + wallet.getCoin().getCapitalizedName() + " connection.");
    }
}
