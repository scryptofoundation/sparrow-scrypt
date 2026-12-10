package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.wallet.Wallet;

public class WalletHistoryFinishedEvent extends WalletHistoryStatusEvent {
    public WalletHistoryFinishedEvent(Wallet wallet) {
        super(wallet, false);
    }

    protected WalletHistoryFinishedEvent(Wallet wallet, String statusMessage) {
        super(wallet, false, statusMessage);
    }
}
