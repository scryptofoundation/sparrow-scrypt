package com.sparrowwallet.sparrow.net;

import com.google.common.net.HostAndPort;
import com.sparrowwallet.sparrow.SparrowWallet;
import com.sparrowwallet.sparrow.io.Config;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The access key for the Scrypto stack's gatekeeper: sent once, as the connection's first line, only to a "Your own"
 * Electrum server it was entered for, and its refusals said in the app's own fixed sentences.
 */
public class StackAccessKeyTest {
    //Never cleaned up: on Windows the app's log file in it stays open for the life of the test JVM
    @TempDir(cleanup = org.junit.jupiter.api.io.CleanupMode.NEVER)
    private static Path tempHome;

    private static final String KEY = "ssk_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";

    @BeforeAll
    public static void setUp() {
        System.setProperty(SparrowWallet.APP_HOME_PROPERTY, tempHome.toString());
    }

    @AfterAll
    public static void tearDown() {
        System.clearProperty(SparrowWallet.APP_HOME_PROPERTY);
    }

    /** A one-connection server: records every line, answers the first with firstReply (null to treat it as a request) and pings with a result. */
    private static List<String> serve(ServerSocket serverSocket, Function<String, String> firstReply) {
        List<String> seen = new CopyOnWriteArrayList<>();
        Thread thread = new Thread(() -> {
            try(Socket accepted = serverSocket.accept()) {
                BufferedReader in = new BufferedReader(new InputStreamReader(accepted.getInputStream(), StandardCharsets.UTF_8));
                PrintWriter out = new PrintWriter(new OutputStreamWriter(accepted.getOutputStream(), StandardCharsets.UTF_8));
                String line;
                boolean first = true;
                while((line = in.readLine()) != null) {
                    seen.add(line.trim());
                    String reply = first ? firstReply.apply(line.trim()) : null;
                    first = false;
                    if(reply != null) {
                        out.println(reply);
                        out.flush();
                        if(reply.contains("-3205")) {
                            return;
                        }
                        continue;
                    }
                    out.println("{\"id\":" + idOf(line) + ",\"result\":null}");
                    out.flush();
                }
            } catch(Exception e) {
                //The test tore the connection down
            }
        });
        thread.setDaemon(true);
        thread.start();
        return seen;
    }

    private static String idOf(String line) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"id\"\\s*:\\s*(\\d+)").matcher(line);
        return m.find() ? m.group(1) : "null";
    }

    private static TcpTransport transport(ServerSocket serverSocket, String key) {
        TcpTransport transport = new TcpTransport(HostAndPort.fromParts("127.0.0.1", serverSocket.getLocalPort()));
        Arrays.fill(transport.readTimeouts, 2);
        transport.setAccessKey(key);
        return transport;
    }

    private static void startReading(TcpTransport transport) {
        Thread reader = new Thread(() -> {
            try {
                transport.readInputLoop();
            } catch(ServerException e) {
                //Closed
            }
        });
        reader.setDaemon(true);
        reader.start();
    }

    private static String ping(int id) {
        return "{\"id\":" + id + ",\"method\":\"server.ping\",\"params\":[]}";
    }

    @Test
    public void sendsStackAuthFirstOnlyWhenKeySet() throws Exception {
        try(ServerSocket serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            List<String> seen = serve(serverSocket, line -> line.contains("stack.auth") ? "{\"jsonrpc\":\"2.0\",\"id\":\"stack-auth\",\"result\":{\"mode\":\"keys\"}}" : null);
            TcpTransport transport = transport(serverSocket, KEY);
            transport.connect();
            startReading(transport);
            assertTrue(transport.pass(ping(1)).contains("\"result\""));
            assertTrue(seen.get(0).contains("\"method\":\"stack.auth\"") && seen.get(0).contains(KEY), "the key is the first line");
            assertTrue(seen.get(1).contains("server.ping"));
            transport.close();
        }
        try(ServerSocket serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            List<String> seen = serve(serverSocket, line -> null);
            TcpTransport transport = transport(serverSocket, null);
            transport.connect();
            startReading(transport);
            transport.pass(ping(1));
            assertEquals(1, seen.size());
            assertFalse(seen.get(0).contains("stack.auth"), "no key, no unlock line");
            transport.close();
        }
    }

    @Test
    public void error32052ShowsNotAcceptedSentence() throws Exception {
        try(ServerSocket serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            serve(serverSocket, line -> "{\"jsonrpc\":\"2.0\",\"id\":\"stack-auth\",\"error\":{\"code\":-32052,\"message\":\"server words\"}}");
            TcpTransport transport = transport(serverSocket, KEY);
            ServerException e = assertThrows(ServerException.class, transport::connect);
            assertEquals("The access key was not accepted.", e.getMessage());
        }
    }

    @Test
    public void error32051ShowsNeedsKeySentence() throws Exception {
        try(ServerSocket serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            serve(serverSocket, line -> "{\"jsonrpc\":\"2.0\",\"id\":" + idOf(line) + ",\"error\":{\"code\":-32051,\"message\":\"server words\"}}");
            TcpTransport transport = transport(serverSocket, null);
            transport.connect();
            startReading(transport);
            AccessKeyException e = assertThrows(AccessKeyException.class, () -> transport.pass(ping(1)));
            assertEquals("This server needs an access key.", e.getMessage());
            transport.close();
        }
    }

    @Test
    public void unknownMethodReplyCarriesOnWithoutKey() throws Exception {
        try(ServerSocket serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            List<String> seen = serve(serverSocket, line -> "{\"jsonrpc\":\"2.0\",\"id\":\"stack-auth\",\"error\":{\"code\":-32601,\"message\":\"unknown method\"}}");
            TcpTransport transport = transport(serverSocket, KEY);
            transport.connect();
            startReading(transport);
            assertTrue(transport.pass(ping(1)).contains("\"result\""));
            assertEquals(2, seen.size());
            transport.close();
        }
    }

    /** Counts what is passed to the transport, so a retry shows even after the server has closed the connection. */
    private static class CountingTransport implements com.github.arteam.simplejsonrpc.client.Transport {
        private final TcpTransport transport;
        private final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();

        CountingTransport(TcpTransport transport) {
            this.transport = transport;
        }

        @Override
        public String pass(String request) throws java.io.IOException {
            calls.incrementAndGet();
            return transport.pass(request);
        }
    }

    private static AccessKeyException accessKeyIn(Throwable throwable) {
        return com.google.common.base.Throwables.getCausalChain(throwable).stream().filter(AccessKeyException.class::isInstance)
                .map(AccessKeyException.class::cast).findFirst().orElse(null);
    }

    @Test
    public void needsKeyReachesTheCallerWithoutRetries() throws Exception {
        for(ElectrumServerRpc rpc : List.of(new SimpleElectrumServerRpc(), new BatchedElectrumServerRpc(0, 25))) {
            try(ServerSocket serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                serve(serverSocket, line -> "{\"jsonrpc\":\"2.0\",\"id\":" + idOf(line) + ",\"error\":{\"code\":-32051,\"message\":\"server words\"}}");
                TcpTransport transport = transport(serverSocket, null);
                transport.connect();
                startReading(transport);
                CountingTransport counting = new CountingTransport(transport);
                RuntimeException e = assertThrows(RuntimeException.class, () -> rpc.getServerVersion(counting, "Sparrow", new String[] {"1.4"}));
                assertEquals(1, counting.calls.get(), rpc.getClass().getSimpleName() + " must not retry a refusal");
                AccessKeyException found = accessKeyIn(e);
                assertNotNull(found, "the refusal reaches the caller");
                assertEquals("This server needs an access key.", found.getMessage());
                transport.close();
            }
        }
    }

    @Test
    public void connectionFailureShowsTheFixedSentence() {
        //As getServerVersion throws it: the library wraps the transport's IOException, the RPC class wraps that
        Throwable fromRpc = new ElectrumServerRpcException("Error getting server version",
                new IllegalStateException("I/O error during a request processing", new AccessKeyException(AccessKeyException.NEEDS_KEY)));
        assertEquals("This server needs an access key.", new com.sparrowwallet.sparrow.event.ConnectionFailedEvent(fromRpc, com.sparrowwallet.drongo.Coin.LITECOIN).getMessage());
        //As connect() throws it when the key is refused
        Throwable fromConnect = new ServerException(AccessKeyException.NOT_ACCEPTED, new AccessKeyException(AccessKeyException.NOT_ACCEPTED));
        assertEquals("The access key was not accepted.", new com.sparrowwallet.sparrow.event.ConnectionFailedEvent(fromConnect, com.sparrowwallet.drongo.Coin.LITECOIN).getMessage());
    }

    private static java.security.KeyStore selfSignedKeys;

    /** A self-signed certificate for 127.0.0.1, made by the JDK's own keytool for this run: no CA vouches for it. */
    private static synchronized java.security.KeyStore selfSignedKeys() throws Exception {
        if(selfSignedKeys != null) {
            return selfSignedKeys;
        }
        Path store = java.nio.file.Files.createTempFile("stack-access-key-test", ".p12");
        java.nio.file.Files.delete(store);
        try {
            boolean windows = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win");
            Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", windows ? "keytool.exe" : "keytool").toString(), "-genkeypair", "-alias", "test",
                    "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1", "-storetype", "PKCS12",
                    "-keystore", store.toString(), "-storepass", "changeit", "-keypass", "changeit").redirectErrorStream(true).start();
            String said = new String(keytool.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(keytool.waitFor(60, java.util.concurrent.TimeUnit.SECONDS) && keytool.exitValue() == 0, "keytool: " + said);
            java.security.KeyStore keys = java.security.KeyStore.getInstance("PKCS12");
            try(java.io.InputStream in = java.nio.file.Files.newInputStream(store)) {
                keys.load(in, "changeit".toCharArray());
            }
            selfSignedKeys = keys;
            return keys;
        } finally {
            java.nio.file.Files.deleteIfExists(store);
        }
    }

    @Test
    public void keyRefusedOverSelfSignedTlsBeforeAnyKeyIsWritten() throws Exception {
        javax.net.ssl.KeyManagerFactory keyManagers = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(selfSignedKeys(), "changeit".toCharArray());
        javax.net.ssl.SSLContext context = javax.net.ssl.SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), null, null);
        try(ServerSocket serverSocket = context.getServerSocketFactory().createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            List<String> seen = serve(serverSocket, line -> line.contains("stack.auth") ? "{\"jsonrpc\":\"2.0\",\"id\":\"stack-auth\",\"result\":{\"mode\":\"keys\"}}" : null);
            Config.get().setAccessKey("127.0.0.1", KEY);
            try {
                TcpTransport transport = (TcpTransport)ElectrumServer.newTransport(ServerType.ELECTRUM_SERVER, new com.sparrowwallet.sparrow.io.Server("ssl://127.0.0.1:" + serverSocket.getLocalPort()), null, null);
                ServerException e = assertThrows(ServerException.class, transport::connect, "a certificate no CA vouches for is never trusted with a key");
                assertTrue(seen.isEmpty(), "nothing was written: " + seen);
                //Said in the app's sentence, not as a TLS failure, which would offer to delete a saved certificate as changed
                assertFalse(e instanceof TlsServerException);
                assertEquals("An access key is only sent over a verified secure connection.", new com.sparrowwallet.sparrow.event.ConnectionFailedEvent(e, com.sparrowwallet.drongo.Coin.LITECOIN).getMessage());
            } finally {
                Config.get().setAccessKey("127.0.0.1", null);
            }
        }
    }

    @Test
    public void keyRefusedOverPlainTcpWithoutConnecting() throws Exception {
        try(ServerSocket serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            serverSocket.setSoTimeout(500);
            Config.get().setAccessKey("127.0.0.1", KEY);
            try {
                ServerException e = assertThrows(ServerException.class, () -> ElectrumServer.newTransport(ServerType.ELECTRUM_SERVER,
                        new com.sparrowwallet.sparrow.io.Server("tcp://127.0.0.1:" + serverSocket.getLocalPort()), null, null));
                assertEquals("An access key is only sent over a verified secure connection.", e.getMessage());
                assertEquals("An access key is only sent over a verified secure connection.", new com.sparrowwallet.sparrow.event.ConnectionFailedEvent(e, com.sparrowwallet.drongo.Coin.LITECOIN).getMessage());
                assertThrows(java.net.SocketTimeoutException.class, serverSocket::accept, "nothing connected");
            } finally {
                Config.get().setAccessKey("127.0.0.1", null);
            }
        }
    }

    @Test
    public void keyToAnOnionHostGoesThroughTor() throws Exception {
        String onion = "abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvw.onion";
        Config.get().setAccessKey(onion, KEY);
        try {
            //Never a direct socket: the onion name would be looked up in local DNS and the key sent in plain text
            assertInstanceOf(TorTcpTransport.class, ElectrumServer.newTransport(ServerType.ELECTRUM_SERVER, new com.sparrowwallet.sparrow.io.Server("tcp://" + onion + ":50001"), null, null));
        } finally {
            Config.get().setAccessKey(onion, null);
        }
    }

    @Test
    public void keyRouteDecision() {
        String refused = "An access key is only sent over a verified secure connection.";
        //An onion host: only through the proxy or Tor, never resolved and reached directly
        assertNull(AccessKeyException.routeRefusal(false, true, true));
        assertEquals(refused, AccessKeyException.routeRefusal(false, true, false));
        //Any other host without verified TLS: refused, proxy or not
        assertEquals(refused, AccessKeyException.routeRefusal(false, false, true));
        assertEquals(refused, AccessKeyException.routeRefusal(false, false, false));
        //Verified TLS: allowed, proxy or not
        assertNull(AccessKeyException.routeRefusal(true, false, true));
        assertNull(AccessKeyException.routeRefusal(true, false, false));
    }

    @Test
    public void neverSendsKeyToPublicServers() {
        HostAndPort host = HostAndPort.fromParts("electrum.example", 50002);
        Config.get().setAccessKey(host.getHost(), KEY);
        try {
            assertEquals(KEY, ElectrumServer.accessKeyFor(ServerType.ELECTRUM_SERVER, host));
            assertNull(ElectrumServer.accessKeyFor(ServerType.PUBLIC_ELECTRUM_SERVER, host));
            assertNull(ElectrumServer.accessKeyFor(ServerType.BITCOIN_CORE, host));
            assertNull(ElectrumServer.accessKeyFor(ServerType.ELECTRUM_SERVER, HostAndPort.fromParts("other.example", 50002)));
        } finally {
            Config.get().setAccessKey(host.getHost(), null);
        }
        assertNull(Config.get().getAccessKey(host.getHost()), "an empty key is removed");
    }
}
