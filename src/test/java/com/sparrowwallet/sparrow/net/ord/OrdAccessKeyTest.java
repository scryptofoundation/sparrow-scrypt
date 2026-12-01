package com.sparrowwallet.sparrow.net.ord;

import com.sun.net.httpserver.HttpServer;
import com.sparrowwallet.sparrow.net.AccessKeyException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ord behind the stack's gatekeeper: unlock once with the key in a header, carry the ticket after, unlock again once on
 * an expired ticket, and never put the key in a URL.
 */
public class OrdAccessKeyTest {
    private static final String KEY = "ssk_BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB";

    private HttpServer server;
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private final AtomicInteger unlocks = new AtomicInteger();
    private volatile String validTicket = "v1.00000001.9999999999.first";
    private volatile int expireNextChecks = 0;
    private volatile boolean refuseKey = false;
    //Where the server sends its answers (302) and its unlock (307) instead, when set
    private volatile String redirectTo = null;
    private volatile boolean redirectAuth = false;
    //Answers every request but the unlock with a 401 that is not the stack's: another server's own login, say
    private volatile boolean plain401 = false;
    //Plain ord with no gatekeeper when set: the unlock answers this status, and everything else is open
    private volatile int plainOrdAuthStatus = 0;

    //The same ord server over https (a certificate made for this run, trusted only by the test's own TLS context) and plain
    //http (reached as an onion host through the SOCKS stub): a key goes only over verified TLS or to an onion host by proxy
    private static final String ONION = "abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvw.onion";
    private static java.security.KeyStore serverKeys;
    private static javax.net.ssl.SSLContext trust;
    private HttpServer plainServer;
    private volatile String currentBase;

    /** A certificate for 127.0.0.1, made by the JDK's own keytool for this run, and a TLS context trusting only it. */
    private static synchronized void certificate() throws Exception {
        if(serverKeys != null) {
            return;
        }
        java.nio.file.Path store = java.nio.file.Files.createTempFile("ord-access-key-test", ".p12");
        java.nio.file.Files.delete(store);
        try {
            boolean windows = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win");
            Process keytool = new ProcessBuilder(java.nio.file.Path.of(System.getProperty("java.home"), "bin", windows ? "keytool.exe" : "keytool").toString(), "-genkeypair", "-alias", "test",
                    "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1", "-storetype", "PKCS12",
                    "-keystore", store.toString(), "-storepass", "changeit", "-keypass", "changeit").redirectErrorStream(true).start();
            String said = new String(keytool.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(keytool.waitFor(60, java.util.concurrent.TimeUnit.SECONDS) && keytool.exitValue() == 0, "keytool: " + said);
            java.security.KeyStore keys = java.security.KeyStore.getInstance("PKCS12");
            try(java.io.InputStream in = java.nio.file.Files.newInputStream(store)) {
                keys.load(in, "changeit".toCharArray());
            }
            java.security.KeyStore trusted = java.security.KeyStore.getInstance("PKCS12");
            trusted.load(null, null);
            trusted.setCertificateEntry("test", keys.getCertificate("test"));
            javax.net.ssl.TrustManagerFactory trustManagers = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
            trustManagers.init(trusted);
            javax.net.ssl.SSLContext context = javax.net.ssl.SSLContext.getInstance("TLS");
            context.init(null, trustManagers.getTrustManagers(), null);
            serverKeys = keys;
            trust = context;
        } finally {
            java.nio.file.Files.deleteIfExists(store);
        }
    }

    private String httpsBase() {
        return "https://127.0.0.1:" + server.getAddress().getPort();
    }

    private String onionBase() {
        return "http://" + ONION + ":" + plainServer.getAddress().getPort();
    }

    /** A client of the ord server: over verified https when direct, as an onion host when through the proxy. */
    private OrdClient client(com.sparrowwallet.sparrow.net.HttpClientService proxied, String key) {
        currentBase = proxied == null ? httpsBase() : onionBase();
        return new OrdClient(currentBase, proxied, key, proxied == null ? trust : null);
    }

    @BeforeEach
    public void start() throws Exception {
        certificate();
        javax.net.ssl.KeyManagerFactory keyManagers = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(serverKeys, "changeit".toCharArray());
        javax.net.ssl.SSLContext serverContext = javax.net.ssl.SSLContext.getInstance("TLS");
        serverContext.init(keyManagers.getKeyManagers(), null, null);
        com.sun.net.httpserver.HttpsServer https = com.sun.net.httpserver.HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        https.setHttpsConfigurator(new com.sun.net.httpserver.HttpsConfigurator(serverContext));
        server = https;
        plainServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        com.sun.net.httpserver.HttpHandler handler = exchange -> {
            String path = exchange.getRequestURI().toString();
            String key = exchange.getRequestHeaders().getFirst("X-Access-Key");
            String ticket = exchange.getRequestHeaders().getFirst("X-Stack-Ticket");
            seen.add(exchange.getRequestMethod() + " " + path + " key=" + key + " ticket=" + ticket);
            int status;
            String body;
            String location = null;
            if(plainOrdAuthStatus != 0) {
                status = path.equals("/stack/auth") ? plainOrdAuthStatus : 200;
                body = path.equals("/stack/auth") ? "Not Found" : "{\"chain\":\"mainnet\",\"height\":3214900}";
            } else if(path.equals("/stack/auth") && redirectAuth) {
                status = 307;
                body = "";
                location = redirectTo;
            } else if(path.equals("/stack/auth")) {
                if(refuseKey || !KEY.equals(key)) {
                    status = 403;
                    body = "{\"error\":\"access_key_not_accepted\"}";
                } else {
                    int n = unlocks.incrementAndGet();
                    validTicket = "v1.00000001.9999999999.t" + n;
                    status = 200;
                    body = "{\"ticket\":\"" + validTicket + "\",\"expires_at\":9999999999,\"mode\":\"keys\"}";
                }
            } else if(plain401) {
                status = 401;
                body = "Unauthorized";
            } else if(ticket == null) {
                status = 401;
                body = "{\"error\":\"access_key_required\"}";
            } else if(expireNextChecks > 0 || !ticket.equals(validTicket)) {
                expireNextChecks = Math.max(0, expireNextChecks - 1);
                status = 401;
                body = "{\"error\":\"ticket_expired\"}";
            } else if(redirectTo != null) {
                status = 302;
                body = "";
                location = redirectTo;
            } else {
                status = 200;
                body = "{\"chain\":\"mainnet\",\"height\":3214900}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if(location != null) {
                exchange.getResponseHeaders().add("Location", location);
            }
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        };
        server.createContext("/", handler);
        plainServer.createContext("/", handler);
        server.start();
        plainServer.start();
    }

    @AfterEach
    public void stop() {
        server.stop(0);
        plainServer.stop(0);
        OrdClient.forgetTickets();
    }

    private String status(OrdClient client) throws IOException {
        return client.transport().json(currentBase + "/status", null);
    }

    @Test
    public void ordUnlocksOnceAndReusesTicket() throws Exception {
        OrdClient client = client(null, KEY);
        assertTrue(status(client).contains("3214900"));
        assertTrue(status(client).contains("3214900"));
        assertTrue(status(client(null, KEY)).contains("3214900"), "a new client for the same server reuses the ticket");
        assertEquals(1, unlocks.get());
        assertTrue(seen.get(0).startsWith("POST /stack/auth key=" + KEY));
        assertTrue(seen.stream().skip(1).allMatch(s -> s.contains("key=null") && s.contains("ticket=" + validTicket)), seen.toString());
    }

    @Test
    public void ordExpiredTicketUnlocksOnceAndRetriesOnce() throws Exception {
        OrdClient client = client(null, KEY);
        status(client);
        expireNextChecks = 1;
        assertTrue(status(client).contains("3214900"));
        assertEquals(2, unlocks.get());
        expireNextChecks = 5;
        AccessKeyException e = assertThrows(AccessKeyException.class, () -> status(client));
        assertEquals("This server needs an access key.", e.getMessage());
        assertEquals(3, unlocks.get(), "one unlock and one retry, never a loop");
    }

    @Test
    public void ordRefusedKeySaysNotAccepted() {
        refuseKey = true;
        AccessKeyException e = assertThrows(AccessKeyException.class, () -> status(client(null, KEY)));
        assertEquals("The access key was not accepted.", e.getMessage());
    }

    @Test
    public void ordWithoutKeyAtAKeyedServerSaysNeedsKey() {
        AccessKeyException e = assertThrows(AccessKeyException.class, () -> status(client(null, null)));
        assertEquals("This server needs an access key.", e.getMessage());
        assertEquals(1, seen.size(), "no unlock without a key");
    }

    @Test
    public void ordKeyNeverInUrl() throws Exception {
        OrdClient client = client(null, KEY);
        status(client);
        assertTrue(seen.stream().noneMatch(s -> s.split(" key=")[0].contains(KEY)), seen.toString());
    }

    /** Another server, standing in for where a redirect points: it notes every request and the key headers it carried. */
    private static HttpServer otherServer(List<String> otherSeen) throws IOException {
        HttpServer other = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        other.createContext("/", exchange -> {
            otherSeen.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " key=" + exchange.getRequestHeaders().getFirst("X-Access-Key")
                    + " ticket=" + exchange.getRequestHeaders().getFirst("X-Stack-Ticket"));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        other.start();
        return other;
    }

    private void assertRedirectsNotFollowed(com.sparrowwallet.sparrow.net.HttpClientService proxied) throws IOException {
        List<String> otherSeen = new CopyOnWriteArrayList<>();
        HttpServer other = otherServer(otherSeen);
        try {
            redirectTo = "http://127.0.0.1:" + other.getAddress().getPort() + "/status";
            OrdClient.HttpStatusException answer = assertThrows(OrdClient.HttpStatusException.class, () -> status(client(proxied, KEY)));
            assertEquals(302, answer.getStatus(), "a redirect is a failure");
            OrdClient.forgetTickets();
            redirectAuth = true;
            OrdClient.HttpStatusException unlock = assertThrows(OrdClient.HttpStatusException.class, () -> status(client(proxied, KEY)));
            assertEquals(307, unlock.getStatus(), "a redirected unlock is a failure");
        } finally {
            other.stop(0);
        }
        assertTrue(otherSeen.isEmpty(), "nothing reaches the redirect's host: " + otherSeen);
    }

    @Test
    public void ordNeverFollowsARedirectDirect() throws Exception {
        assertRedirectsNotFollowed(null);
    }

    @Test
    public void ordNeverFollowsARedirectThroughTheProxy() throws Exception {
        throughProxy(this::assertRedirectsNotFollowed);
    }

    private interface ProxiedCheck {
        void run(com.sparrowwallet.sparrow.net.HttpClientService proxied) throws Exception;
    }

    /** Runs check with a client whose requests go through a SOCKS stub, and makes sure they went only to the ord server. */
    private void throughProxy(ProxiedCheck check) throws Exception {
        List<String> destinations = new CopyOnWriteArrayList<>();
        try(java.net.ServerSocket socks = new java.net.ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread acceptor = new Thread(() -> socksAcceptLoop(socks, destinations), "TestSocksProxy");
            acceptor.setDaemon(true);
            acceptor.start();
            com.sparrowwallet.sparrow.net.HttpClientService proxied = new com.sparrowwallet.sparrow.net.HttpClientService(com.google.common.net.HostAndPort.fromParts("127.0.0.1", socks.getLocalPort()));
            try {
                check.run(proxied);
            } finally {
                proxied.stop();
            }
        }
        assertFalse(destinations.isEmpty(), "the requests went through the proxy");
        List<String> own = List.of(ONION + ":" + plainServer.getAddress().getPort(), "127.0.0.1:" + server.getAddress().getPort());
        assertTrue(destinations.stream().allMatch(own::contains), "the proxy was only asked for the ord server: " + destinations);
    }

    /** Only the stack's own 401 words mean a key is needed; any other 401 stays the HTTP status it is, and no unlock is retried for it. */
    private void assertPlain401IsNotNeedsKey(com.sparrowwallet.sparrow.net.HttpClientService proxied) {
        plain401 = true;
        OrdClient.HttpStatusException withoutKey = assertThrows(OrdClient.HttpStatusException.class, () -> status(client(proxied, null)));
        assertEquals(401, withoutKey.getStatus());
        OrdClient.HttpStatusException withKey = assertThrows(OrdClient.HttpStatusException.class, () -> status(client(proxied, KEY)));
        assertEquals(401, withKey.getStatus());
        assertEquals(1, unlocks.get(), "a plain 401 renews no ticket");
        assertFalse(withKey.getMessage().contains("Unauthorized"), "the server's words are never shown");
        plain401 = false;
        OrdClient.forgetTickets();
        AccessKeyException stackWords = assertThrows(AccessKeyException.class, () -> status(client(proxied, null)));
        assertEquals("This server needs an access key.", stackWords.getMessage());
    }

    /** A key set for a host that runs plain ord: no /stack/auth there means no gatekeeper, so carry on without the key. */
    @Test
    public void ordKeyForPlainOrdCarriesOnWithoutTicket() throws Exception {
        for(int authStatus : new int[] {404, 405}) {
            seen.clear();
            OrdClient.forgetTickets();
            plainOrdAuthStatus = authStatus;
            OrdClient client = client(null, KEY);
            assertTrue(status(client).contains("3214900"));
            assertTrue(status(client).contains("3214900"));
            assertTrue(status(client(null, KEY)).contains("3214900"));
            assertEquals(1, seen.stream().filter(s -> s.startsWith("POST /stack/auth")).count(), "asked once, then known to have no gatekeeper: " + seen);
            assertTrue(seen.stream().skip(1).allMatch(s -> s.contains("key=null") && s.contains("ticket=null")), seen.toString());
        }
    }

    /** The stack's gatekeeper is at the origin's root, as nginx serves it, whatever path the ord server is under. */
    @Test
    public void ordUnlocksAtTheOriginRoot() throws Exception {
        OrdClient client = new OrdClient(httpsBase() + "/ord", null, KEY, trust);
        assertTrue(client.transport().json(httpsBase() + "/ord/status", null).contains("3214900"));
        assertTrue(seen.get(0).startsWith("POST /stack/auth key=" + KEY), seen.toString());
        assertEquals(1, unlocks.get());
    }

    @Test
    public void ordPlain401IsNotNeedsKeyDirect() {
        assertPlain401IsNotNeedsKey(null);
    }

    @Test
    public void ordPlain401IsNotNeedsKeyThroughTheProxy() throws Exception {
        throughProxy(this::assertPlain401IsNotNeedsKey);
    }

    private static void socksAcceptLoop(java.net.ServerSocket socks, List<String> destinations) {
        while(!socks.isClosed()) {
            try {
                java.net.Socket client = socks.accept();
                Thread handler = new Thread(() -> socksHandle(client, destinations), "TestSocksProxyConn");
                handler.setDaemon(true);
                handler.start();
            } catch(IOException e) {
                return;
            }
        }
    }

    /** Minimal SOCKS4/4a and SOCKS5 (no auth, CONNECT only), relaying to what it is asked for and noting it. */
    private static void socksHandle(java.net.Socket client, List<String> destinations) {
        try(client) {
            java.io.DataInputStream in = new java.io.DataInputStream(client.getInputStream());
            java.io.OutputStream out = client.getOutputStream();
            int version = in.readUnsignedByte();
            String host;
            int port;
            if(version == 4) {
                in.readUnsignedByte();
                port = in.readUnsignedShort();
                byte[] ip = in.readNBytes(4);
                readNullTerminated(in);
                boolean socks4a = ip[0] == 0 && ip[1] == 0 && ip[2] == 0 && ip[3] != 0;
                host = socks4a ? readNullTerminated(in) : InetAddress.getByAddress(ip).getHostAddress();
                out.write(new byte[] {0, 0x5A, 0, 0, 0, 0, 0, 0});
            } else if(version == 5) {
                in.readNBytes(in.readUnsignedByte());
                out.write(new byte[] {5, 0});
                in.readUnsignedByte();
                in.readUnsignedByte();
                in.readUnsignedByte();
                int addressType = in.readUnsignedByte();
                if(addressType == 3) {
                    host = new String(in.readNBytes(in.readUnsignedByte()), StandardCharsets.US_ASCII);
                } else {
                    host = InetAddress.getByAddress(in.readNBytes(addressType == 4 ? 16 : 4)).getHostAddress();
                }
                port = in.readUnsignedShort();
                out.write(new byte[] {5, 0, 0, 1, 0, 0, 0, 0, 0, 0});
            } else {
                return;
            }
            out.flush();
            destinations.add(host + ":" + port);
            try(java.net.Socket upstream = new java.net.Socket(host.endsWith(".onion") ? "127.0.0.1" : host, port)) {
                Thread up = new Thread(() -> socksPipe(in, upstream), "TestSocksProxyUp");
                up.setDaemon(true);
                up.start();
                socksPipe(upstream.getInputStream(), client);
            }
        } catch(IOException e) {
            //Closed
        }
    }

    private static void socksPipe(java.io.InputStream from, java.net.Socket to) {
        try {
            from.transferTo(to.getOutputStream());
        } catch(IOException e) {
            //Closed
        }
    }

    private static String readNullTerminated(java.io.DataInputStream in) throws IOException {
        StringBuilder value = new StringBuilder();
        for(int b = in.readUnsignedByte(); b != 0; b = in.readUnsignedByte()) {
            value.append((char)b);
        }
        return value.toString();
    }

    @Test
    public void ordKeyNeverSentOverPlainHttp() {
        String plain = "http://127.0.0.1:" + plainServer.getAddress().getPort();
        AccessKeyException e = assertThrows(AccessKeyException.class, () -> new OrdClient(plain, null, KEY).transport().json(plain + "/status", null));
        assertEquals("An access key is only sent over a verified secure connection.", e.getMessage());
        assertTrue(seen.isEmpty(), "nothing reached the server: " + seen);
    }

    @Test
    public void ordKeyToAnOnionHostOnlyThroughTheProxy() throws Exception {
        //Directly, the onion name would be looked up in local DNS, which anyone can answer, and the key sent in plain text
        AccessKeyException e = assertThrows(AccessKeyException.class, () -> new OrdClient(onionBase(), null, KEY).transport().json(onionBase() + "/status", null));
        assertEquals("An access key is only sent over a verified secure connection.", e.getMessage());
        assertTrue(seen.isEmpty(), "nothing reached the server: " + seen);
        //Through the proxy, Tor reaches the onion host end to end
        throughProxy(proxied -> assertTrue(status(client(proxied, KEY)).contains("3214900")));
        assertEquals(1, unlocks.get());
    }

    @Test
    public void ordKeyNeverSentOverUnverifiedTls() throws Exception {
        //Directly, with the JDK's own trust store: no CA vouches for this run's certificate
        IOException direct = assertThrows(IOException.class, () -> new OrdClient(httpsBase(), null, KEY).transport().json(httpsBase() + "/status", null));
        assertTrue(com.google.common.base.Throwables.getCausalChain(direct).stream().anyMatch(javax.net.ssl.SSLException.class::isInstance), direct.toString());
        //Through the proxy: tern's Jetty client checks the certificate chain and the host name too
        throughProxy(proxied -> {
            IOException proxiedFailure = assertThrows(IOException.class, () -> new OrdClient(httpsBase(), proxied, KEY).transport().json(httpsBase() + "/status", null));
            assertTrue(com.google.common.base.Throwables.getCausalChain(proxiedFailure).stream().anyMatch(javax.net.ssl.SSLException.class::isInstance), proxiedFailure.toString());
        });
        assertTrue(seen.isEmpty(), "nothing reached the server: " + seen);
    }

    @Test
    public void proxiedClientMustVerifyCertificates() {
        assertTrue(OrdClient.verifiesCertificates(new org.eclipse.jetty.util.ssl.SslContextFactory.Client()));
        assertFalse(OrdClient.verifiesCertificates(new org.eclipse.jetty.util.ssl.SslContextFactory.Client(true)), "trusting every certificate");
        org.eclipse.jetty.util.ssl.SslContextFactory.Client noHostCheck = new org.eclipse.jetty.util.ssl.SslContextFactory.Client();
        noHostCheck.setEndpointIdentificationAlgorithm(null);
        assertFalse(OrdClient.verifiesCertificates(noHostCheck), "not checking the host name");
        assertFalse(OrdClient.verifiesCertificates(null));
    }

    @Test
    public void ordKeyNeverSentToAnotherHost() throws Exception {
        OrdClient client = new OrdClient("https://ordinalslite.com", null, KEY);
        assertFalse(client.sendsKeyTo(httpsBase() + "/status"), "a dialect's other host never gets the key");
        assertTrue(client.sendsKeyTo("https://ordinalslite.com/status"));
    }
}
