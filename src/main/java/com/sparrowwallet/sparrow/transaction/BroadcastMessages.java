package com.sparrowwallet.sparrow.transaction;

/** What to tell the user after a broadcast that did not clearly succeed. The same transaction can be broadcast again, a new payment could pay twice. */
final class BroadcastMessages {
    static final String UNKNOWN_TITLE = "Transaction may have been sent";

    private BroadcastMessages() {
    }

    /** @param privatePayment whether the payment is made from an MWEB wallet, which no block explorer shows */
    private static String check(boolean privatePayment) {
        return "before you have checked the wallet's transactions and " + (privatePayment ? "asked the receiver" : "a block explorer") + ".";
    }

    /** No answer, or an error that does not say whether the transaction was taken. */
    static String unknown(boolean privatePayment) {
        return "It is not known whether this transaction was sent. It may have gone out. You can broadcast this same transaction again, that cannot pay twice. " +
                "Do not create a new payment " + check(privatePayment) + " Details are in the log (Help > Show Log File).";
    }

    /** The server has taken the transaction, but it was not seen since. */
    static String timeout(String reason, boolean privatePayment) {
        return reason + " You can broadcast this same transaction again. Do not create a new payment for it " + check(privatePayment);
    }

    static String missingOrSpent() {
        return "The server returned an error indicating some or all of the UTXOs this transaction is spending are missing or have already been spent. " +
                "This can also mean that the transaction was already sent. Check the wallet's transactions before you create a new payment.";
    }

    /** @param earlierUnknown whether an earlier try of the same transaction had no clear result */
    static String refused(String reason, boolean earlierUnknown) {
        return earlierUnknown ? reason + "\n\nAn earlier try may still have gone out." : reason;
    }
}
