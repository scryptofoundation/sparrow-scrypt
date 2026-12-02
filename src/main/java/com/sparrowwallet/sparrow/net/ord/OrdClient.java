package com.sparrowwallet.sparrow.net.ord;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.net.HostAndPort;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.sparrow.AppServices;
import com.sparrowwallet.sparrow.io.Config;
import com.sparrowwallet.sparrow.net.AccessKeyException;
import com.sparrowwallet.sparrow.net.HttpClientService;
import com.sparrowwallet.tern.http.client.HttpUsage;
import org.eclipse.jetty.client.InputStreamResponseListener;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpMethod;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.Map;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * A client for an ord-litecoin server's JSON API: which inscriptions and runes sit on an output, inscription
 * details and content. Every response is untrusted: bodies are size-capped, ids and rune names are checked before
 * they are kept or put into a URL, and nothing fetched is ever executed or shown in a web view. The API differs by server,\n * so the paths and parsers live in an OrdDialect (ord 0.20, or Nintondo's indexer for Bellscoin, Dogecoin and Pepecoin);\n * this class keeps the transport: requests, size caps and proxy rules, for every host a dialect talks to.\n */
public class OrdClient {
    public static final int MAX_JSON_CHARS = 4_000_000;
    public static final int MAX_CONTENT_BYTES = 2_000_000;
    /** The dialect name of ord 0.5 servers such as ord-junkcoin, whose status carries no chain; see dialect(). */
    public static final String LEGACY_DIALECT = LegacyOrdDialect.NAME;
    public static final String DOGECOIN_HTML_DIALECT = OrdDogecoinHtmlDialect.NAME;
    private static final long MAX_HEIGHT_DIFFERENCE = 3;
    private static final int TIMEOUT_SECONDS = 30;
    //The most of a 401's body read to tell the stack's own refusal from another server's
    private static final int MAX_UNAUTHORIZED_BODY = 1024;
    static final Pattern INSCRIPTION_ID = Pattern.compile("[0-9a-f]{64}i\\d{1,10}");
    private static final Pattern OUTPOINT = Pattern.compile("[0-9a-f]{64}:\\d{1,10}");
    static final Pattern RUNE_NAME = Pattern.compile("[A-Z•]{1,40}");
    static final Pattern DIGITS = Pattern.compile("\\d{1,40}");
    static final int MAX_DIVISIBILITY = 38;
    private static final String NO_SYMBOL = "¤";
    private static final ObjectMapper objectMapper = new ObjectMapper();

    private final String baseUrl;
    private final HttpClient httpClient;
    //The app's client carrying Tor or the user's SOCKS proxy (the JDK client cannot use SOCKS); null for direct
    private final HttpClientService proxiedClient;
    //Nintondo is known by host name; any other server is asked for /status on first use to tell ord 0.20 from ord 0.5
    private volatile OrdDialect dialect;
    private final Transport transport = new Transport() {
        @Override
        public String json(String url, String postBody) throws IOException {
            return OrdClient.this.json(url, postBody);
        }

        @Override
        public byte[] bytes(String url, String accept, int maxBytes) throws IOException {
            return request(url, null, accept, maxBytes);
        }
    };

    //A Scrypto stack's access key, sent only to baseUrl's own host, once per ticket; null for every other server
    private final String accessKey;
    //Session tickets by server (scheme, host and port), shared by every client of that server; "" means the server is open
    private static final java.util.concurrent.ConcurrentHashMap<String, String> TICKETS = new java.util.concurrent.ConcurrentHashMap<>();

    public OrdClient(String baseUrl) {
        this(baseUrl, null);
    }

    OrdClient(String baseUrl, HttpClientService proxiedClient) {
        this(baseUrl, proxiedClient, null);
    }

    OrdClient(String baseUrl, HttpClientService proxiedClient, String accessKey) {
        this(baseUrl, proxiedClient, accessKey, null);
    }

    /** sslContext: for tests only, the TLS context of the direct client in place of the JDK's default (CA trust store, host name checked). */
    OrdClient(String baseUrl, HttpClientService proxiedClient, String accessKey, javax.net.ssl.SSLContext sslContext) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        //Redirects are never followed (a 3xx is a failure), so no header can be carried on to another host
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NEVER);
        if(sslContext != null) {
            builder.sslContext(sslContext);
        }
        this.httpClient = builder.build();
        this.proxiedClient = proxiedClient;
        this.dialect = OrdServer.isNintondo(this.baseUrl) ? new NintondoDialect(this.baseUrl) : null;
        this.accessKey = accessKey == null || accessKey.isBlank() ? null : accessKey.strip();
    }

    /** The access key for "Your own" server only, entered for its exact host. */
    private static String accessKeyFor(String baseUrl) {
        if(Config.get().getInscriptionServerMode() != InscriptionServerMode.CUSTOM) {
            return null;
        }
        try {
            return Config.get().getAccessKey(URI.create(baseUrl).getHost());
        } catch(IllegalArgumentException e) {
            return null;
        }
    }

    /** Whether requests to this server carry an access key, which a browser opening one of its pages could not send. */
    public static boolean takesAccessKey(String baseUrl) {
        String accessKey = accessKeyFor(baseUrl);
        return accessKey != null && !accessKey.isBlank();
    }

    /** Whether a Jetty client checks a server's certificate chain against the trust store and its host name. */
    static boolean verifiesCertificates(org.eclipse.jetty.util.ssl.SslContextFactory sslContextFactory) {
        return sslContextFactory != null && !sslContextFactory.isTrustAll() && "HTTPS".equalsIgnoreCase(sslContextFactory.getEndpointIdentificationAlgorithm());
    }

    /**
     * Why this client may not send its key or ticket, or null when it may: only over https with the certificate and host
     * name verified (the JDK client always does; the proxy's Jetty client is checked), or to an onion host through the proxy.
     */
    private String keyRouteRefusal() {
        boolean https = baseUrl.regionMatches(true, 0, "https://", 0, 8);
        boolean verifiedTls = https && (proxiedClient == null || proxiedClientVerifies());
        return AccessKeyException.routeRefusal(verifiedTls, OrdServer.isOnion(baseUrl), proxiedClient != null);
    }

    private boolean proxiedClientVerifies() {
        try {
            return verifiesCertificates(proxiedClient.getHttpClient(HttpUsage.DEFAULT).getJettyHttpClient().getSslContextFactory());
        } catch(Exception e) {
            //No client to check: not known to verify
            return false;
        }
    }

    /** Drops every cached session ticket, so the next request unlocks with the key as it is now. */
    public static void forgetTickets() {
        TICKETS.clear();
    }

    private static String origin(String url) {
        URI uri = URI.create(url);
        return (uri.getScheme() + "://" + uri.getRawAuthority()).toLowerCase(java.util.Locale.ROOT);
    }

    /** Whether a request to url carries this client's key or ticket: only to baseUrl's own server, never a dialect's other hosts. */
    boolean sendsKeyTo(String url) {
        try {
            return accessKey != null && origin(url).equals(origin(baseUrl));
        } catch(IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * A client following the app's proxy settings. With a proxy or Tor wanted, it never connects directly, and plain
     * http is refused unless the server is an onion service (an exit node could read or forge the answers).
     */
    public static OrdClient forApp(String baseUrl) throws IOException {
        boolean proxyWanted = Config.get().isUseProxy() || AppServices.isTorRunning() || Config.get().requiresInternalTor();
        String accessKey = accessKeyFor(baseUrl);
        if(!proxyWanted) {
            return new OrdClient(baseUrl, null, accessKey);
        }
        HostAndPort proxy = AppServices.getTorProxy();
        if(proxy == null) {
            throw new IOException("A proxy or Tor is enabled but not available, so the inscriptions server is not contacted directly.");
        }
        if(baseUrl.startsWith("http://") && !OrdServer.isOnion(baseUrl)) {
            throw new IOException("This inscriptions server uses plain http, which is not safe through a proxy or Tor. Use an https or .onion server.");
        }
        return new OrdClient(baseUrl, AppServices.getHttpClientService(), accessKey);
    }

    /** The transport this client uses, so other index clients (tokens) share its proxy rules and size caps. */
    public Transport transport() {
        return transport;
    }

    /** Whether the text is a well-formed inscription id (the same rule as every id this client accepts). */
    public static boolean isInscriptionId(String id) {
        return id != null && INSCRIPTION_ID.matcher(id).matches();
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getHost() {
        return URI.create(baseUrl).getHost();
    }

    /** The name of the API dialect this client speaks, for messages; until the server has been asked, a non-Nintondo one is assumed to be ord 0.20. */
    public String dialect() {
        OrdDialect known = dialect;
        return known == null ? Ord020Dialect.NAME : known.name();
    }

    /** The server's answer to /status, fetched once, tells which dialect it speaks. */
    private OrdDialect resolve() throws IOException {
        OrdDialect known = dialect;
        if(known == null) {
            synchronized(this) {
                known = dialect;
                if(known == null) {
                    String status = json(baseUrl + "/status", null);
                    //A bare OK is ord 0.5; ord-dogecoin, which serves HTML only, tells itself apart on its home page
                    String home = null;
                    if(status != null && status.trim().equals("OK")) {
                        try {
                            home = json(baseUrl + "/", null);
                        } catch(IOException e) {
                            home = null;
                        }
                    }
                    known = detect(baseUrl, status, home);
                    dialect = known;
                }
            }
        }
        return known;
    }

    /**
     * Picks the dialect from the server's URL and its /status answer: Nintondo's hosts by name, a JSON status naming
     * a chain is ord 0.20 (ord-litecoin, as at ordliteverse.com), a bare OK is ord 0.5 (ord-junkcoin).
     */
    static OrdDialect detect(String url, String statusBody) throws IOException {
        return detect(url, statusBody, null);
    }

    /** As above; homeBody is the server's home page, asked only when the status is a bare OK, which tells ord-dogecoin apart. */
    static OrdDialect detect(String url, String statusBody, String homeBody) throws IOException {
        if(OrdServer.isNintondo(url)) {
            return new NintondoDialect(url);
        }
        String body = statusBody == null ? "" : statusBody.trim();
        if(body.equals("OK")) {
            if(homeBody != null && homeBody.toLowerCase(java.util.Locale.ROOT).contains("shibescription")) {
                return new OrdDogecoinHtmlDialect(url);
            }
            return new LegacyOrdDialect(url);
        }
        if(body.startsWith("{")) {
            try {
                if(objectMapper.readTree(body).path("chain").isTextual()) {
                    return new Ord020Dialect(url);
                }
            } catch(Exception e) {
                //Not JSON, so not an ord server either
            }
        }
        throw new IOException("Not an inscriptions server");
    }

    public OrdStatus status() throws IOException {
        return resolve().status(transport);
    }

    static OrdStatus nintondoStatus(String json, com.sparrowwallet.drongo.Coin coin) throws IOException {
        return NintondoDialect.parseStatus(json, coin);
    }

    public void requireChain(Network network) throws IOException {
        requireChain(status(), network);
    }

    /**
     * Checks that the server indexes the wallet's coin and network, throwing a ChainException that says why when it does
     * not or when that cannot be told.
     * <ul>
     * <li>ord 0.5 (ord-junkcoin) names no chain, so its indexed height must be within a few blocks of the coin's current
     * tip. With no current tip (the app is connected to another coin's server, or to none) it is not accepted: a wallet's
     * stored height is not used, as it stops advancing while another coin is connected.</li>
     * <li>Nintondo's status names the coin and network (checked when it is parsed).</li>
     * <li>ord 0.20 names only the network. For a coin other than Litecoin its block 0 must also be the coin's genesis
     * block, so an ord-litecoin server set as Custom for Dogecoin is refused. Litecoin keeps the network check alone.</li>
     * </ul>
     * @param tip the coin's current tip from its own connected Electrum server, or null when the app is not connected to it
     */
    public void checkChain(OrdStatus status, Network network, com.sparrowwallet.drongo.Coin coin, Integer tip) throws IOException {
        checkChain(resolve(), transport, status, network, coin, tip);
    }

    static void checkChain(OrdDialect dialect, Transport t, OrdStatus status, Network network, com.sparrowwallet.drongo.Coin coin, Integer tip) throws IOException {
        if(LegacyOrdDialect.UNKNOWN_CHAIN.equals(status.chain())) {
            if(tip == null) {
                throw new ChainException("Connect to " + coin.getCapitalizedName() + " to check the inscriptions server: an ord 0.5 server does not name its chain, so it is checked against "
                        + coin.getCapitalizedName() + "'s current block height");
            }
            if(Math.abs(status.height() - tip) > MAX_HEIGHT_DIFFERENCE) {
                throw new ChainException("Inscriptions server is at height " + status.height() + ", " + coin.getCapitalizedName() + " is at " + tip
                        + ", so it is not a " + coin.getCapitalizedName() + " server or is far behind");
            }
            return;
        }
        requireChain(status, network);
        if(coin != com.sparrowwallet.drongo.Coin.LITECOIN && dialect instanceof Ord020Dialect ord) {
            String expected = ChainGenesis.hash(coin, network);
            if(expected == null) {
                throw new ChainException("Cannot check that this inscriptions server is for " + coin.getCapitalizedName() + " " + network.toDisplayString());
            }
            String genesis;
            try {
                genesis = ord.genesis(t);
            } catch(HttpStatusException e) {
                genesis = null;
            }
            if(genesis == null) {
                throw new ChainException("Inscriptions server did not give its first block hash, so it cannot be checked to be a " + coin.getCapitalizedName() + " server");
            }
            if(!expected.equals(genesis)) {
                throw new ChainException("Inscriptions server is for another chain (its block 0 is " + genesis.substring(0, 16) + "...), not a "
                        + coin.getCapitalizedName() + " " + network.toDisplayString() + " server");
            }
        }
    }

    /** The Settings test: the server's status, its chain checked as the background check does, as one line of text. */
    public String testServer(Network network, com.sparrowwallet.drongo.Coin coin, Integer tip, boolean runes) throws IOException {
        OrdStatus status = status();
        return testServer(resolve(), transport, status, network, coin, tip, runes);
    }

    /**
     * An ord 0.5 server without the coin's current tip is reported, not refused (the background check holds its answers
     * until the app is connected to the coin); everything else must pass checkChain. Runes are named only on coins with runes.
     */
    static String testServer(OrdDialect dialect, Transport t, OrdStatus status, Network network, com.sparrowwallet.drongo.Coin coin, Integer tip, boolean runes) throws IOException {
        if(LegacyOrdDialect.UNKNOWN_CHAIN.equals(status.chain())) {
            String connected = "Connected: " + dialect.name() + " server, indexed to height " + status.height();
            if(tip == null) {
                return connected + ". Connect to " + coin.getCapitalizedName() + " to check its chain (an ord 0.5 server is checked by block height).";
            }
            checkChain(dialect, t, status, network, coin, tip);
            return connected + " (chain checked by height)";
        }
        checkChain(dialect, t, status, network, coin, tip);
        return "Connected: " + status.chain() + ", height " + status.height() + (runes ? ", runes indexed: " + (status.runeIndex() ? "yes" : "no") : "");
    }

    /** The server is not for the wallet's chain, or which chain it is for cannot be told. */
    public static class ChainException extends IOException {
        public ChainException(String message) {
            super(message);
        }
    }

    public static void requireChain(OrdStatus status, Network network) throws IOException {
        String expected = switch(network) {
            case MAINNET -> "mainnet";
            case TESTNET -> "testnet";
            case TESTNET4 -> "testnet4";
            case SIGNET -> "signet";
            case REGTEST -> "regtest";
        };
        if(!expected.equals(status.chain())) {
            throw new IOException("Inscriptions server is on " + status.chain() + ", wallet is on " + network.toDisplayString());
        }
    }

    /** The server's view of each outpoint, in request order. */
    public List<OrdOutput> outputs(List<String> outpoints) throws IOException {
        for(String outpoint : outpoints) {
            if(!OUTPOINT.matcher(outpoint).matches()) {
                throw new IllegalArgumentException("Invalid outpoint " + outpoint);
            }
        }

        return resolve().outputs(transport, outpoints);
    }

    public OrdOutput output(String outpoint) throws IOException {
        if(!OUTPOINT.matcher(outpoint).matches()) {
            throw new IllegalArgumentException("Invalid outpoint " + outpoint);
        }
        return resolve().output(transport, outpoint);
    }

    static OrdOutput parseNintondoMeta(String outpoint, String json) throws IOException {
        return NintondoDialect.parseMeta(outpoint, json);
    }

    public OrdInscription inscription(String id) throws IOException {
        requireId(id);
        return resolve().inscription(transport, id);
    }

    /** A rune by its spaced name, as shown in output balances. */
    public OrdRune rune(String spacedName) throws IOException {
        if(spacedName == null || !RUNE_NAME.matcher(spacedName).matches()) {
            throw new IllegalArgumentException("Invalid rune name " + spacedName);
        }
        return parseRune(json(baseUrl + "/rune/" + java.net.URLEncoder.encode(spacedName, StandardCharsets.UTF_8), null));
    }

    /** The inscription's content, at most MAX_CONTENT_BYTES. */
    public byte[] content(String id) throws IOException {
        requireId(id);
        return resolve().content(transport, id);
    }

    public String explorerUrl(String id) {
        requireId(id);
        //ord 0.20 and ord 0.5 share the page address, so no request is needed to name it
        return (dialect == null ? new Ord020Dialect(baseUrl) : dialect).explorerUrl(baseUrl, id);
    }

    private static void requireId(String id) {
        if(id == null || !INSCRIPTION_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid inscription id " + id);
        }
    }

    private String json(String url, String postBody) throws IOException {
        return new String(request(url, postBody, "application/json", MAX_JSON_CHARS), StandardCharsets.UTF_8);
    }

    /**
     * One request to an absolute URL; a dialect may use several hosts, and each takes the same proxy route. To a Scrypto
     * stack with a key, the key is sent once (header, never the URL) for a session ticket, and the ticket after that. A
     * refused ticket is renewed once and the request tried once more, never in a loop. Only a 401 in the stack's own
     * words means a key is needed; any other 401 stays an HTTP status.
     */
    private byte[] request(String url, String jsonBody, String accept, int maxBytes) throws IOException {
        if(!sendsKeyTo(url)) {
            try {
                return send(url, jsonBody, accept, maxBytes, Map.of());
            } catch(HttpStatusException e) {
                if(e.isStackRefusal() && accessKey == null && origin(url).equals(origin(baseUrl))) {
                    throw new AccessKeyException(AccessKeyException.NEEDS_KEY);
                }
                throw e;
            }
        }

        //Checked before anything is sent: neither the key nor a ticket goes over a connection that is not verified
        String refusal = keyRouteRefusal();
        if(refusal != null) {
            throw new AccessKeyException(refusal);
        }

        try {
            return send(url, jsonBody, accept, maxBytes, ticketHeader(ticket(false)));
        } catch(HttpStatusException e) {
            if(!e.isStackRefusal()) {
                throw e;
            }
        }
        try {
            return send(url, jsonBody, accept, maxBytes, ticketHeader(ticket(true)));
        } catch(HttpStatusException e) {
            if(e.isStackRefusal()) {
                throw new AccessKeyException(AccessKeyException.NEEDS_KEY);
            }
            throw e;
        }
    }

    private static Map<String, String> ticketHeader(String ticket) {
        return ticket.isEmpty() ? Map.of() : Map.of("X-Stack-Ticket", ticket);
    }

    /** The cached ticket for this server, or a new one from /stack/auth when there is none or renew is set. */
    private String ticket(boolean renew) throws IOException {
        String origin = origin(baseUrl);
        synchronized(TICKETS) {
            String cached = TICKETS.get(origin);
            if(cached != null && !renew) {
                return cached;
            }
            byte[] answer;
            try {
                //At the origin's root, where the stack's nginx serves it, whatever path ord is under (as the phone does)
                answer = send(origin + "/stack/auth", "", "application/json", 4096, Map.of("X-Access-Key", accessKey));
            } catch(HttpStatusException e) {
                TICKETS.remove(origin);
                if(e.getStatus() == 404 || e.getStatus() == 405) {
                    //No gatekeeper here (plain ord): remember that, and carry on without the key
                    TICKETS.put(origin, "");
                    return "";
                }
                if(e.getStatus() == 403 || e.getStatus() == 401) {
                    throw new AccessKeyException(AccessKeyException.NOT_ACCEPTED);
                }
                throw e;
            }
            com.fasterxml.jackson.databind.JsonNode ticket = objectMapper.readTree(answer).path("ticket");
            String value = ticket.isTextual() ? ticket.asText() : "";
            TICKETS.put(origin, value);
            return value;
        }
    }

    private byte[] send(String url, String jsonBody, String accept, int maxBytes, Map<String, String> headers) throws IOException {
        if(proxiedClient != null) {
            return proxiedRequest(url, jsonBody, accept, maxBytes, headers);
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(TIMEOUT_SECONDS)).header("Accept", accept);
        headers.forEach(builder::header);
        HttpRequest request = jsonBody == null ? builder.GET().build()
                : builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(jsonBody)).build();
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try(InputStream in = response.body()) {
                if(response.statusCode() / 100 != 2) {
                    throw new HttpStatusException(response.statusCode(), response.statusCode() == 401 && isStackRefusal(in));
                }
                return readCapped(in, maxBytes, TIMEOUT_SECONDS * 1000L);
            }
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted contacting " + getHost(), e);
        }
    }

    private byte[] proxiedRequest(String url, String jsonBody, String accept, int maxBytes, Map<String, String> headers) throws IOException {
        //The shared client's proxy can be cleared elsewhere (Tor restarting); never fall through to a direct connection
        if(proxiedClient.getTorProxy() == null) {
            throw new IOException("No proxy available for " + getHost() + "; not connecting directly.");
        }
        try {
            org.eclipse.jetty.client.HttpClient jetty = proxiedClient.getHttpClient(HttpUsage.DEFAULT).getJettyHttpClient();
            //Never follow a redirect: Jetty would send the key or ticket on to the Location host; a 3xx is a failure below
            Request request = jetty.newRequest(url).method(jsonBody == null ? HttpMethod.GET : HttpMethod.POST)
                    .headers(fields -> fields.add("Accept", accept)).timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).followRedirects(false);
            for(Map.Entry<String, String> header : headers.entrySet()) {
                request.headers(fields -> fields.add(header.getKey(), header.getValue()));
            }
            if(jsonBody != null) {
                request.body(new StringRequestContent("application/json", jsonBody, StandardCharsets.UTF_8));
            }
            //Jetty's authentication handler takes every 401 without a WWW-Authenticate header (the stack sends none), buffers
            //its body and fails the exchange, so the stream below never gets it; a request listener still sees the content
            java.io.ByteArrayOutputStream unauthorizedBody = new java.io.ByteArrayOutputStream();
            request.onResponseContent((answer, buffer) -> {
                if(answer.getStatus() == 401) {
                    synchronized(unauthorizedBody) {
                        java.nio.ByteBuffer content = buffer.duplicate();
                        int take = Math.min(content.remaining(), Math.max(0, MAX_UNAUTHORIZED_BODY + 1 - unauthorizedBody.size()));
                        byte[] bytes = new byte[take];
                        content.get(bytes);
                        unauthorizedBody.write(bytes, 0, take);
                    }
                }
            });
            InputStreamResponseListener listener = new InputStreamResponseListener();
            request.send(listener);
            Response response = listener.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            try(InputStream in = listener.getInputStream()) {
                if(response.getStatus() / 100 != 2) {
                    boolean stackRefusal = false;
                    if(response.getStatus() == 401) {
                        //Reading to the end (or the failure) means every content notification has been made
                        stackRefusal = isStackRefusal(in);
                        synchronized(unauthorizedBody) {
                            stackRefusal = stackRefusal || isStackRefusal(new java.io.ByteArrayInputStream(unauthorizedBody.toByteArray()));
                        }
                    }
                    throw new HttpStatusException(response.getStatus(), stackRefusal);
                }
                return readCapped(in, maxBytes, TIMEOUT_SECONDS * 1000L);
            }
        } catch(IOException e) {
            throw e;
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted contacting " + getHost(), e);
        } catch(Exception e) {
            throw new IOException("Could not reach " + getHost() + ": " + e.getMessage(), e);
        }
    }

    /**
     * Whether a 401's body is the stack's own refusal: {"error":"access_key_required"} or {"error":"ticket_expired"}.
     * Read from at most a small capped body; one too large, too slow or unreadable is not the stack's, and its words are
     * never kept or shown.
     */
    static boolean isStackRefusal(InputStream in) {
        try {
            String said = objectMapper.readTree(readCapped(in, MAX_UNAUTHORIZED_BODY, 10_000L)).path("error").asText("");
            return said.equals("access_key_required") || said.equals("ticket_expired");
        } catch(Exception e) {
            return false;
        }
    }

    /**
     * Reads at most maxBytes, giving up after timeoutMillis. A request timeout only covers the wait for headers, so a
     * server that sends headers and then trickles the body would otherwise hold the single checking thread forever.
     */
    static byte[] readCapped(InputStream in, int maxBytes, long timeoutMillis) throws IOException {
        java.util.concurrent.atomic.AtomicBoolean timedOut = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.ScheduledFuture<?> watchdog = WATCHDOG.schedule(() -> {
            timedOut.set(true);
            try {
                in.close();
            } catch(IOException e) {
                //Closing is only to unblock the read
            }
        }, timeoutMillis, TimeUnit.MILLISECONDS);
        try {
            byte[] data = in.readNBytes(maxBytes + 1);
            if(timedOut.get()) {
                throw new IOException("Inscriptions server took too long to answer");
            }
            if(data.length > maxBytes) {
                throw new ContentTooLargeException(maxBytes);
            }
            return data;
        } catch(IOException e) {
            if(timedOut.get() && !(e instanceof ContentTooLargeException)) {
                throw new IOException("Inscriptions server took too long to answer", e);
            }
            throw e;
        } finally {
            watchdog.cancel(false);
        }
    }

    private static final java.util.concurrent.ScheduledExecutorService WATCHDOG = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Inscriptions server watchdog");
        thread.setDaemon(true);
        return thread;
    });

    static JsonNode readTree(String json) throws IOException {
        if(json.length() > MAX_JSON_CHARS) {
            throw new IOException("Inscriptions server response too large");
        }
        try {
            return objectMapper.readTree(json);
        } catch(Exception e) {
            throw new IOException("Unreadable inscriptions server response", e);
        }
    }

    public static OrdStatus parseStatus(String json) throws IOException {
        return Ord020Dialect.parseStatus(json);
    }

    static List<OrdOutput> parseOutputs(List<String> outpoints, String json) throws IOException {
        return Ord020Dialect.parseOutputs(outpoints, json);
    }

    static OrdOutput parseOutput(String outpoint, String json) throws IOException {
        return Ord020Dialect.parseOutput(outpoint, json);
    }

    static OrdInscription parseInscription(String json) throws IOException {
        return Ord020Dialect.parseInscription(json);
    }
    static String symbol(JsonNode node) {
        if(!node.isTextual() || node.asText().codePointCount(0, node.asText().length()) != 1) {
            return NO_SYMBOL;
        }
        int codePoint = node.asText().codePointAt(0);
        int type = Character.getType(codePoint);
        if(Character.isISOControl(codePoint) || type == Character.FORMAT || type == Character.UNASSIGNED || type == Character.PRIVATE_USE || type == Character.SURROGATE) {
            return NO_SYMBOL;
        }
        return node.asText();
    }

    private static com.sparrowwallet.drongo.ordinals.Runestone.Terms terms(JsonNode terms) {
        if(!terms.isObject()) {
            return null;
        }
        return new com.sparrowwallet.drongo.ordinals.Runestone.Terms(unsigned(terms.path("amount")), unsigned(terms.path("cap")),
                height(terms.path("height").path(0)), height(terms.path("height").path(1)), height(terms.path("offset").path(0)), height(terms.path("offset").path(1)));
    }

    private static java.math.BigInteger unsigned(JsonNode node) {
        return node.isIntegralNumber() && node.bigIntegerValue().signum() >= 0 ? node.bigIntegerValue() : null;
    }

    private static Long height(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToLong() && node.asLong() >= 0 ? node.asLong() : null;
    }

    public static OrdRune parseRune(String json) throws IOException {
        JsonNode node = readTree(json);
        JsonNode entry = node.path("entry");
        String name = entry.path("spaced_rune").asText("");
        JsonNode divisibility = entry.path("divisibility");
        if(!RUNE_NAME.matcher(name).matches() || !divisibility.isInt() || divisibility.asInt() < 0 || divisibility.asInt() > MAX_DIVISIBILITY) {
            throw new IOException("Unexpected rune from inscriptions server");
        }
        try {
            return new OrdRune(com.sparrowwallet.drongo.ordinals.RuneId.parse(node.path("id").asText("")), name, divisibility.asInt(), symbol(entry.path("symbol")),
                    node.path("mintable").asBoolean(false), terms(entry.path("terms")), unsigned(entry.path("mints")));
        } catch(IllegalArgumentException e) {
            throw new IOException("Unexpected rune id from inscriptions server");
        }
    }

    public static class HttpStatusException extends IOException {
        private final int status;
        private final boolean stackRefusal;

        public HttpStatusException(int status) {
            this(status, false);
        }

        HttpStatusException(int status, boolean stackRefusal) {
            super("Inscriptions server returned HTTP " + status);
            this.status = status;
            this.stackRefusal = stackRefusal;
        }

        public int getStatus() {
            return status;
        }

        /** A 401 in the stack's own words (a key or a new ticket is needed), not some other server's login. */
        boolean isStackRefusal() {
            return stackRefusal;
        }
    }

    public static class ContentTooLargeException extends IOException {
        public ContentTooLargeException(int maxBytes) {
            super("Content larger than " + maxBytes + " bytes");
        }
    }
}
