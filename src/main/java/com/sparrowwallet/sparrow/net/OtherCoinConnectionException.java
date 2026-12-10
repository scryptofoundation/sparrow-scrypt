package com.sparrowwallet.sparrow.net;

/**
 * A task asked for the server connection while it belonged to another coin, or before its own coin's was made. The one
 * connection follows the focused wallet's coin, so this is the guard keeping a wallet off another chain's server: neither
 * the server nor the wallet has failed, and the task is made again when its coin connects.
 */
public class OtherCoinConnectionException extends ServerException {
    public OtherCoinConnectionException(String message) {
        super(message);
    }

    /** True when this failure, or anything it wraps, is such a refusal. */
    public static boolean isCause(Throwable throwable) {
        for(Throwable t = throwable; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if(t instanceof OtherCoinConnectionException) {
                return true;
            }
        }
        return false;
    }
}
