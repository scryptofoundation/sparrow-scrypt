package com.sparrowwallet.sparrow.net.esplora;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A web server that refuses a request as one too many (HTTP 429, "Too Many Attempts") or fails it (5xx, or no connection) is asked again
 * after a growing delay, a bounded number of times, and the error then surfaces as it always did. What the server answers about the request
 * itself, a 404 for a transaction it does not have, is never asked again. No test here waits: the sleeps are recorded and move a fake clock.
 */
public class EsploraClientRetryTest {
    private static final String TXID = "cb39cd6f3b692f94c01c4eac24446bc0295d015fc254c9ee371e9bb2b71f86ac";

    private record Answer(int status, String body, String retryAfter) {
        Answer(int status, String body) {
            this(status, body, null);
        }
    }

    private HttpServer server;
    //What the server answers, request by request. The last is repeated for every request after it
    private final List<Answer> script = new CopyOnWriteArrayList<>();
    private final AtomicInteger requests = new AtomicInteger();

    private final AtomicLong now = new AtomicLong(1_000_000);
    //The waits before a retry, and the waits of the limiter for the host, in milliseconds
    private final List<Long> retrySleeps = new ArrayList<>();
    private final List<Long> hostSleeps = new ArrayList<>();
    private HostRequestLimiter limiter;
    private EsploraClient client;

    @BeforeEach
    public void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            Answer answer = script.get(Math.min(requests.getAndIncrement(), script.size() - 1));
            if(answer.retryAfter() != null) {
                exchange.getResponseHeaders().add("Retry-After", answer.retryAfter());
            }
            byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(answer.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();

        //No spacing, so that every wait of the limiter recorded here is a hold on the host
        limiter = new HostRequestLimiter(2, 0, now::get, nanos -> {
            hostSleeps.add(TimeUnit.NANOSECONDS.toMillis(nanos));
            now.addAndGet(nanos);
        });
        client = client("http://127.0.0.1:" + server.getAddress().getPort(), false);
    }

    private EsploraClient client(String baseUrl, boolean applicationThread) {
        return new EsploraClient(baseUrl, null, limiter, nanos -> {
            retrySleeps.add(TimeUnit.NANOSECONDS.toMillis(nanos));
            now.addAndGet(nanos);
        }, () -> 0d, () -> applicationThread);
    }

    @AfterEach
    public void stopServer() {
        server.stop(0);
    }

    @Test
    public void aLimitedRequestIsMadeAgainAfterAGrowingDelay() throws EsploraException {
        script.addAll(List.of(new Answer(429, "Too Many Attempts."), new Answer(429, "Too Many Attempts."), new Answer(200, "1203623")));

        Assertions.assertEquals(1203623, client.getTipHeight());
        Assertions.assertEquals(3, requests.get());
        Assertions.assertEquals(List.of(1000L, 2000L), retrySleeps);
    }

    @Test
    public void theServersRetryAfterIsWaitedFor() throws EsploraException {
        script.addAll(List.of(new Answer(429, "Too Many Attempts.", "7"), new Answer(200, "1203623")));

        Assertions.assertEquals(1203623, client.getTipHeight());
        Assertions.assertEquals(2, requests.get());
        Assertions.assertEquals(List.of(7000L), retrySleeps);
    }

    @Test
    public void aServerThatStaysLimitedSurfacesAfterThreeRetries() {
        script.add(new Answer(429, "Too Many Attempts."));

        EsploraException e = Assertions.assertThrows(EsploraException.class, () -> client.getTipHeight());
        Assertions.assertEquals(429, e.getStatus());
        Assertions.assertEquals(4, requests.get());
        Assertions.assertEquals(List.of(1000L, 2000L, 4000L), retrySleeps);
    }

    @Test
    public void aServerThatAsksForTooLongIsNotWaitedForButIsLeftAlone() throws EsploraException {
        script.addAll(List.of(new Answer(429, "Too Many Attempts.", "120"), new Answer(200, "1203623")));

        EsploraException e = Assertions.assertThrows(EsploraException.class, () -> client.getTipHeight());
        Assertions.assertEquals(429, e.getStatus());
        Assertions.assertEquals(1, requests.get());
        Assertions.assertTrue(retrySleeps.isEmpty());

        //The next request to the host, from whichever wallet, is held for the longest that is waited
        Assertions.assertEquals(1203623, client.getTipHeight());
        Assertions.assertEquals(List.of(60_000L), hostSleeps);
    }

    @Test
    public void aLimitedHostIsHeldForEveryRequestToIt() throws EsploraException {
        script.addAll(List.of(new Answer(429, "Too Many Attempts.", "7"), new Answer(200, "1203623")));
        client.getTipHeight();

        //The retry slept through the hold itself, so the limiter had nothing left to wait for
        Assertions.assertEquals(List.of(7000L), retrySleeps);
        Assertions.assertTrue(hostSleeps.isEmpty());
    }

    @Test
    public void aServerErrorIsRetriedAndThenSurfaces() throws EsploraException {
        script.addAll(List.of(new Answer(503, "unavailable"), new Answer(200, "1203623")));
        Assertions.assertEquals(1203623, client.getTipHeight());
        Assertions.assertEquals(2, requests.get());
        Assertions.assertEquals(List.of(1000L), retrySleeps);

        script.clear();
        requests.set(0);
        retrySleeps.clear();
        script.add(new Answer(502, "bad gateway"));
        EsploraException e = Assertions.assertThrows(EsploraException.class, () -> client.getTipHeight());
        Assertions.assertEquals(502, e.getStatus());
        Assertions.assertEquals(3, requests.get());
        Assertions.assertEquals(List.of(1000L, 2000L), retrySleeps);
    }

    @Test
    public void anAnswerIsNotRetried() {
        script.add(new Answer(404, "Transaction not found"));

        EsploraException e = Assertions.assertThrows(EsploraException.class, () -> client.getTransactionHex(TXID));
        Assertions.assertEquals(404, e.getStatus());
        Assertions.assertEquals(1, requests.get());
        Assertions.assertTrue(retrySleeps.isEmpty());
        Assertions.assertFalse(limiter.isFailing());
    }

    @Test
    public void afterTheRetriesRunOutTheNextRequestsGetOneAttemptUntilTheHostAnswers() throws EsploraException {
        script.add(new Answer(503, "unavailable"));
        Assertions.assertThrows(EsploraException.class, () -> client.getTipHeight());
        Assertions.assertEquals(3, requests.get());

        //A history load goes on to the next address after a failure: it does not spend the retries on each
        Assertions.assertThrows(EsploraException.class, () -> client.getAddressTransactions("address1"));
        Assertions.assertThrows(EsploraException.class, () -> client.getAddressTransactions("address2"));
        Assertions.assertEquals(5, requests.get());
        Assertions.assertEquals(List.of(1000L, 2000L), retrySleeps);

        //The host answers, and the next failure is retried again
        script.clear();
        script.addAll(List.of(new Answer(200, "1203623"), new Answer(503, "unavailable"), new Answer(200, "1203624")));
        requests.set(0);
        retrySleeps.clear();
        Assertions.assertEquals(1203623, client.getTipHeight());
        Assertions.assertEquals(1203624, client.getTipHeight());
        Assertions.assertEquals(3, requests.get());
        Assertions.assertEquals(List.of(1000L), retrySleeps);
    }

    @Test
    public void aRefusedBroadcastIsNotSentAgain() {
        script.add(new Answer(500, "sendrawtransaction RPC error: {\"code\":-26,\"message\":\"dust\"}"));

        EsploraException e = Assertions.assertThrows(EsploraException.class, () -> client.broadcast("00"));
        Assertions.assertEquals("dust", e.getMessage());
        Assertions.assertEquals(1, requests.get());
        Assertions.assertTrue(retrySleeps.isEmpty());
    }

    @Test
    public void aBroadcastTheLimitedServerDidNotTakeIsSentAgain() throws EsploraException {
        script.addAll(List.of(new Answer(429, "Too Many Attempts."), new Answer(200, TXID)));

        Assertions.assertEquals(TXID, client.broadcast("00"));
        Assertions.assertEquals(2, requests.get());
        Assertions.assertEquals(List.of(1000L), retrySleeps);
    }

    @Test
    public void aRefusedConnectionIsRetriedAndThenSurfaces() throws Exception {
        int closedPort;
        try(ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            closedPort = socket.getLocalPort();
        }
        EsploraClient unreachable = client("http://127.0.0.1:" + closedPort, false);

        EsploraException e = Assertions.assertThrows(EsploraException.class, unreachable::getTipHeight);
        Assertions.assertEquals(-1, e.getStatus());
        Assertions.assertEquals(List.of(1000L, 2000L), retrySleeps);
        Assertions.assertTrue(limiter.isFailing());
    }

    @Test
    public void nothingWaitsOnTheApplicationThread() {
        script.add(new Answer(429, "Too Many Attempts.", "7"));
        limiter.pause(30_000);
        EsploraClient onApplicationThread = client("http://127.0.0.1:" + server.getAddress().getPort(), true);

        EsploraException e = Assertions.assertThrows(EsploraException.class, onApplicationThread::getTipHeight);
        Assertions.assertEquals(429, e.getStatus());
        Assertions.assertEquals(1, requests.get());
        Assertions.assertTrue(retrySleeps.isEmpty());
        Assertions.assertTrue(hostSleeps.isEmpty());
    }
}
