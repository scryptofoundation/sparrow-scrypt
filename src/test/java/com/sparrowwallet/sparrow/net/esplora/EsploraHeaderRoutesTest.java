package com.sparrowwallet.sparrow.net.esplora;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A web server with no routes for a block header by height is not asked for one on every block and for every transaction. peppool.space has
 * neither route and allows fifteen requests a minute, so each request it can only refuse is one a wallet's addresses do not get.
 * <p>
 * Also which failed requests say nothing about what was asked, and so must not be read as an answer.
 */
public class EsploraHeaderRoutesTest {
    private static final long START = 1_700_000_000_000L;

    @Test
    public void aServerThatHasNeverServedAHeaderIsLeftAloneAfterTwoNotFound() {
        EsploraServerRpc.HeaderRoutes routes = new EsploraServerRpc.HeaderRoutes();
        Assertions.assertFalse(routes.isSkipped(START));

        Assertions.assertFalse(routes.notFound(START), "one may be a height the server has not reached");
        Assertions.assertTrue(routes.notFound(START));
        Assertions.assertTrue(routes.isSkipped(START + 1));
        Assertions.assertTrue(routes.isSkipped(START + EsploraServerRpc.HeaderRoutes.SKIP_MILLIS - 1));

        //Asked again after a while, in case the server has gained the routes
        Assertions.assertFalse(routes.isSkipped(START + EsploraServerRpc.HeaderRoutes.SKIP_MILLIS));
    }

    @Test
    public void aServerThatHasServedAHeaderIsAlwaysAsked() {
        EsploraServerRpc.HeaderRoutes routes = new EsploraServerRpc.HeaderRoutes();
        routes.answered();

        //Its 404 is about that height, not about the route
        for(int i = 0; i < 10; i++) {
            Assertions.assertFalse(routes.notFound(START + i));
        }
        Assertions.assertFalse(routes.isSkipped(START + 10));
    }

    @Test
    public void anAnswerBetweenTwoNotFoundStartsTheCountAgain() {
        EsploraServerRpc.HeaderRoutes routes = new EsploraServerRpc.HeaderRoutes();
        Assertions.assertFalse(routes.notFound(START));
        routes.answered();
        Assertions.assertFalse(routes.notFound(START));
        Assertions.assertFalse(routes.isSkipped(START));
    }

    @Test
    public void aServerWithoutTheRoutesIsAskedTwiceAndThenNotAtAll() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", exchange -> {
            requests.incrementAndGet();
            byte[] body = "{\"message\": \"The route could not be found.\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(404, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        http.start();
        //The connection is made under its coin's scope, as the connection service makes it
        com.sparrowwallet.drongo.Coin scope = com.sparrowwallet.drongo.Coin.beginScope(com.sparrowwallet.drongo.Coin.PEPECOIN);
        try {
            EsploraServerRpc esplora = new EsploraServerRpc("http://127.0.0.1:" + http.getAddress().getPort());
            Set<Integer> heights = new LinkedHashSet<>(List.of(100, 101, 102));

            Map<Integer, String> headers = esplora.getBlockHeaders(null, null, heights);
            Assertions.assertTrue(headers.isEmpty());
            Assertions.assertEquals(2, requests.get(), "the third height is not asked for");

            //The next block, and the next wallet transaction, ask nothing
            Assertions.assertTrue(esplora.getBlockHeaders(null, null, heights).isEmpty());
            Assertions.assertEquals(2, requests.get());
        } finally {
            com.sparrowwallet.drongo.Coin.endScope(scope);
            http.stop(0);
        }
    }

    @Test
    public void aRefusalOrAFailureIsNotAnAnswerAboutTheAddress() {
        Assertions.assertTrue(EsploraServerRpc.isNoAnswer(new EsploraException("limited", 429)));
        Assertions.assertTrue(EsploraServerRpc.isNoAnswer(new EsploraException("failed", 500)));
        Assertions.assertTrue(EsploraServerRpc.isNoAnswer(new EsploraException("failed", 503)));
        Assertions.assertTrue(EsploraServerRpc.isNoAnswer(new EsploraException("no connection")));
        Assertions.assertTrue(EsploraServerRpc.isNoAnswer(new EsploraException("could not be read", new RuntimeException())));

        //What the server said about the address itself
        Assertions.assertFalse(EsploraServerRpc.isNoAnswer(new EsploraException("unknown", 404)));
        Assertions.assertFalse(EsploraServerRpc.isNoAnswer(new EsploraException("invalid", 400)));
    }
}
