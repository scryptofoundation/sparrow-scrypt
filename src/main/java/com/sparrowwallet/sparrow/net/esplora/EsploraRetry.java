package com.sparrowwallet.sparrow.net.esplora;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Which failed requests to a web (Esplora) server are made again, how many times and after how long. Kept apart from the client that acts on
 * it so that each rule can be read and tested on its own.
 * <p>
 * A server that says it is limited (HTTP 429) or fails (5xx), and a connection that could not be made, are tried again after a growing
 * delay. Anything else the server answers is its answer, a 404 for a transaction it does not have among them, and is not asked again.
 */
final class EsploraRetry {
    //A limited server is asked again up to three times, a failing one twice: the first says when to come back, the second does not
    static final int MAX_RETRIES_LIMITED = 3;
    static final int MAX_RETRIES_ERROR = 2;
    //Doubled on each retry: 1 s, 2 s, 4 s, each with up to half as much again added so that wallets held together do not return together
    static final long BASE_DELAY_MILLIS = 1000;
    //A server that asks for longer than this is not waited for inside a request. The error surfaces, and the host is still left alone
    static final long MAX_RETRY_AFTER_MILLIS = 60_000;

    enum Kind {
        /** The server's answer, whatever it is. Not retried. */
        ANSWER,
        /** HTTP 429: too many requests. */
        LIMITED,
        /** HTTP 5xx. */
        SERVER_ERROR,
        /** No answer: the connection failed. */
        CONNECTION_ERROR
    }

    private EsploraRetry() {
    }

    static Kind kindOf(int status) {
        if(status == 429) {
            return Kind.LIMITED;
        }

        return status >= 500 && status <= 599 ? Kind.SERVER_ERROR : Kind.ANSWER;
    }

    /**
     * How many times a request that failed in the given way is made again.
     *
     * @param post a transaction broadcast. A limited server has not taken it, so it is sent again. After an error it may have been taken,
     *             and what the server said about it is what the user has to see, so it is not
     * @param proxied whether the request goes through the app's HTTP client, which makes a request again once itself after a network error
     * @param timedOut whether the connection failed by timing out, which has taken half a minute already
     * @param hostFailing whether a request to the host has just failed after its retries
     */
    static int maxRetries(Kind kind, boolean post, boolean proxied, boolean timedOut, boolean hostFailing) {
        if(hostFailing) {
            return 0;
        }

        return switch(kind) {
            case ANSWER -> 0;
            case LIMITED -> MAX_RETRIES_LIMITED;
            case SERVER_ERROR -> post ? 0 : MAX_RETRIES_ERROR;
            case CONNECTION_ERROR -> post || proxied || timedOut ? 0 : MAX_RETRIES_ERROR;
        };
    }

    /**
     * The wait before the retry after the given attempt (0 is the first request).
     *
     * @param retryAfterMillis what the server asked for in a Retry-After header, or null. Never waited for less than that
     * @param jitter from 0 to 1
     */
    static long delayMillis(int attempt, Long retryAfterMillis, double jitter) {
        double spread = Math.min(Math.max(jitter, 0d), 1d);
        if(retryAfterMillis != null) {
            return retryAfterMillis + (long)(spread * BASE_DELAY_MILLIS);
        }

        long delay = BASE_DELAY_MILLIS << Math.min(Math.max(attempt, 0), 10);
        return delay + (long)(spread * (delay / 2));
    }

    /** Whether the server asked for a longer wait than is made inside a request. */
    static boolean asksTooLong(Long retryAfterMillis) {
        return retryAfterMillis != null && retryAfterMillis > MAX_RETRY_AFTER_MILLIS;
    }

    /**
     * The wait a Retry-After header asks for, which is a number of seconds or an HTTP date, or null where there is none or it cannot be read.
     */
    static Long retryAfterMillis(String header, long nowMillis) {
        if(header == null || header.isBlank()) {
            return null;
        }

        String value = header.trim();
        try {
            long seconds = Long.parseLong(value);
            //Bounded to a day so that the number cannot overflow: anything near that is far past what is waited for
            return seconds < 0 ? null : Math.min(seconds, 86_400L) * 1000;
        } catch(NumberFormatException e) {
            //Not a number of seconds: a date
        }

        try {
            long at = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
            return Math.max(0, at - nowMillis);
        } catch(Exception e) {
            return null;
        }
    }

    /** Whether a failed connection failed by timing out. */
    static boolean isTimeout(Throwable failure) {
        for(Throwable t = failure; t != null; t = t.getCause()) {
            if(t instanceof java.net.http.HttpTimeoutException || t instanceof java.net.SocketTimeoutException) {
                return true;
            }
            if(t.getCause() == t) {
                break;
            }
        }

        return false;
    }
}
