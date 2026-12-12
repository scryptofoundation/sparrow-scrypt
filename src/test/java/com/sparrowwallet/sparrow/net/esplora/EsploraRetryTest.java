package com.sparrowwallet.sparrow.net.esplora;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;

/** The rules for which failed requests to a web server are made again, how many times and after how long. */
public class EsploraRetryTest {
    @Test
    public void onlyALimitedOrFailingServerIsNotAnAnswer() {
        Assertions.assertEquals(EsploraRetry.Kind.LIMITED, EsploraRetry.kindOf(429));
        Assertions.assertEquals(EsploraRetry.Kind.SERVER_ERROR, EsploraRetry.kindOf(500));
        Assertions.assertEquals(EsploraRetry.Kind.SERVER_ERROR, EsploraRetry.kindOf(503));
        //What the server says about the request itself is its answer
        for(int status : new int[] {200, 400, 404, 405}) {
            Assertions.assertEquals(EsploraRetry.Kind.ANSWER, EsploraRetry.kindOf(status), "HTTP " + status);
        }
    }

    @Test
    public void theNumberOfRetriesIsBounded() {
        Assertions.assertEquals(0, EsploraRetry.maxRetries(EsploraRetry.Kind.ANSWER, false, false, false, false));
        Assertions.assertEquals(3, EsploraRetry.maxRetries(EsploraRetry.Kind.LIMITED, false, false, false, false));
        Assertions.assertEquals(2, EsploraRetry.maxRetries(EsploraRetry.Kind.SERVER_ERROR, false, false, false, false));
        Assertions.assertEquals(2, EsploraRetry.maxRetries(EsploraRetry.Kind.CONNECTION_ERROR, false, false, false, false));
    }

    @Test
    public void aBroadcastIsSentAgainOnlyWhereTheServerDidNotTakeIt() {
        Assertions.assertEquals(3, EsploraRetry.maxRetries(EsploraRetry.Kind.LIMITED, true, false, false, false));
        Assertions.assertEquals(0, EsploraRetry.maxRetries(EsploraRetry.Kind.SERVER_ERROR, true, false, false, false));
        Assertions.assertEquals(0, EsploraRetry.maxRetries(EsploraRetry.Kind.CONNECTION_ERROR, true, false, false, false));
    }

    @Test
    public void aFailedConnectionIsNotRetriedOnTopOfTheProxiedClientsOwnRetryOrAfterATimeout() {
        Assertions.assertEquals(0, EsploraRetry.maxRetries(EsploraRetry.Kind.CONNECTION_ERROR, false, true, false, false));
        Assertions.assertEquals(0, EsploraRetry.maxRetries(EsploraRetry.Kind.CONNECTION_ERROR, false, false, true, false));
        //A status still came from the server, proxied or not
        Assertions.assertEquals(3, EsploraRetry.maxRetries(EsploraRetry.Kind.LIMITED, false, true, false, false));
        Assertions.assertEquals(2, EsploraRetry.maxRetries(EsploraRetry.Kind.SERVER_ERROR, false, true, false, false));
    }

    @Test
    public void nothingIsRetriedWhileTheHostIsFailing() {
        for(EsploraRetry.Kind kind : EsploraRetry.Kind.values()) {
            Assertions.assertEquals(0, EsploraRetry.maxRetries(kind, false, false, false, true), kind.name());
        }
    }

    @Test
    public void theDelayDoublesWithUpToHalfAsMuchAgainAdded() {
        Assertions.assertEquals(1000, EsploraRetry.delayMillis(0, null, 0));
        Assertions.assertEquals(2000, EsploraRetry.delayMillis(1, null, 0));
        Assertions.assertEquals(4000, EsploraRetry.delayMillis(2, null, 0));
        Assertions.assertEquals(1500, EsploraRetry.delayMillis(0, null, 1));
        Assertions.assertEquals(5000, EsploraRetry.delayMillis(2, null, 0.5));
    }

    @Test
    public void theServersRetryAfterIsNeverCutShort() {
        Assertions.assertEquals(7000, EsploraRetry.delayMillis(0, 7000L, 0));
        Assertions.assertEquals(8000, EsploraRetry.delayMillis(2, 7000L, 1));
        Assertions.assertFalse(EsploraRetry.asksTooLong(null));
        Assertions.assertFalse(EsploraRetry.asksTooLong(60_000L));
        Assertions.assertTrue(EsploraRetry.asksTooLong(60_001L));
    }

    @Test
    public void retryAfterIsSecondsOrADate() {
        Assertions.assertNull(EsploraRetry.retryAfterMillis(null, 0));
        Assertions.assertNull(EsploraRetry.retryAfterMillis(" ", 0));
        Assertions.assertNull(EsploraRetry.retryAfterMillis("soon", 0));
        Assertions.assertNull(EsploraRetry.retryAfterMillis("-5", 0));
        Assertions.assertEquals(30_000L, EsploraRetry.retryAfterMillis("30", 0));
        Assertions.assertEquals(0L, EsploraRetry.retryAfterMillis("0", 0));

        //Wed, 21 Oct 2015 07:28:00 GMT is 1445412480 seconds after the epoch
        long at = 1445412480000L;
        Assertions.assertEquals(20_000L, EsploraRetry.retryAfterMillis("Wed, 21 Oct 2015 07:28:00 GMT", at - 20_000));
        //A date that has passed asks for no wait
        Assertions.assertEquals(0L, EsploraRetry.retryAfterMillis("Wed, 21 Oct 2015 07:28:00 GMT", at + 5000));
    }

    @Test
    public void aTimeoutIsFoundUnderWhateverWrapsIt() {
        Assertions.assertTrue(EsploraRetry.isTimeout(new java.net.http.HttpTimeoutException("request timed out")));
        Assertions.assertTrue(EsploraRetry.isTimeout(new RuntimeException(new IOException(new SocketTimeoutException("Read timed out")))));
        Assertions.assertFalse(EsploraRetry.isTimeout(new ConnectException("Connection refused")));
        Assertions.assertFalse(EsploraRetry.isTimeout(null));
    }
}
