package com.sparrowwallet.sparrow.net;

import java.io.IOException;

/**
 * A server of the Scrypto stack refused access: it needs an access key, or the one given was refused. Said in the app's
 * own fixed sentences, never the server's words.
 */
public class AccessKeyException extends IOException {
    public static final String NEEDS_KEY = "This server needs an access key.";
    public static final String NOT_ACCEPTED = "The access key was not accepted.";
    public static final String NOT_SECURE = "An access key is only sent over a verified secure connection.";

    /**
     * Why an access key may not go over a connection, or null when it may. Only over TLS verified against the CA trust
     * store with the host name checked, or to an onion host through the proxy or Tor (end to end inside Tor). An onion
     * host reached any other way is looked up in local DNS, which anyone on the network can answer.
     */
    public static String routeRefusal(boolean verifiedTls, boolean onion, boolean viaProxy) {
        if(onion) {
            return viaProxy ? null : NOT_SECURE;
        }
        return verifiedTls ? null : NOT_SECURE;
    }

    public AccessKeyException(String sentence) {
        super(sentence);
    }

    /**
     * The refusal anywhere in a cause chain, or null. The JSON-RPC library wraps a transport's IOException, and the RPC
     * classes wrap that again, so the refusal is seldom the exception itself.
     */
    public static AccessKeyException in(Throwable throwable) {
        for(int depth = 0; throwable != null && depth < 32; depth++, throwable = throwable.getCause()) {
            if(throwable instanceof AccessKeyException accessKeyException) {
                return accessKeyException;
            }
        }
        return null;
    }
}
