package com.sparrowwallet.sparrow.event;

import com.github.arteam.simplejsonrpc.client.exception.JsonRpcException;
import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.sparrow.net.AccessKeyException;
import com.sparrowwallet.sparrow.net.TlsServerException;

public class ConnectionFailedEvent {
    private final Throwable exception;
    private final Coin coin;

    public ConnectionFailedEvent(Throwable exception, Coin coin) {
        this.exception = exception;
        this.coin = coin;
    }

    public Throwable getException() {
        return exception;
    }

    /** The coin whose connection failed. */
    public Coin getCoin() {
        return coin;
    }

    public String getMessage() {
        if(exception instanceof TlsServerException) {
            return exception.getMessage();
        }

        AccessKeyException accessKeyException = AccessKeyException.in(exception);
        if(accessKeyException != null) {
            return accessKeyException.getMessage();
        }

        Throwable cause = (exception.getCause() != null ? exception.getCause() : exception);
        cause = (cause.getCause() != null ? cause.getCause() : cause);

        if(cause instanceof JsonRpcException jsonRpcException && jsonRpcException.getErrorMessage() != null) {
            return jsonRpcException.getErrorMessage().getMessage() +
                    (jsonRpcException.getErrorMessage().getData() != null ? " (" + jsonRpcException.getErrorMessage().getData().asText() + ")" : "");
        }

        String message = splitCamelCase(cause.getClass().getSimpleName().replace("Exception", "Error"));
        return message + " (" + cause.getMessage() + ")";
    }

    static String splitCamelCase(String s) {
        return s.replaceAll(
                String.format("%s|%s|%s",
                        "(?<=[A-Z])(?=[A-Z][a-z])",
                        "(?<=[^A-Z])(?=[A-Z])",
                        "(?<=[A-Za-z])(?=[^A-Za-z])"
                ),
                " "
        );
    }
}
