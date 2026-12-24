package com.sparrowwallet.sparrow.wallet;

/** Thrown where a transaction meant to replace another one would spend none of its coins, so that both could go through. */
final class SecondPaymentException extends IllegalStateException {
    static final String MESSAGE = "This would be a second payment, not a higher fee for the first one. Keep at least one coin of the first payment.";

    SecondPaymentException() {
        super(MESSAGE);
    }
}
