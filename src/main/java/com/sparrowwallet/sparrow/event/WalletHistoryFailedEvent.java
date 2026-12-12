package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.wallet.Wallet;

public class WalletHistoryFailedEvent extends WalletHistoryStatusEvent {
    private final Throwable exception;
    private final Coin coin;

    public WalletHistoryFailedEvent(Wallet wallet, Throwable exception, Coin coin) {
        super(wallet, exception.getMessage());
        this.exception = exception;
        this.coin = coin;
    }

    public Throwable getException() {
        return exception;
    }

    /** The coin whose connection the failed load was made on, which is the wallet's coin. */
    public Coin getCoin() {
        return coin;
    }
}
