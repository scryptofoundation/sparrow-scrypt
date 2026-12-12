package com.sparrowwallet.sparrow.net;

import com.google.common.net.HostAndPort;
import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.protocol.BlockHeader;
import com.sparrowwallet.sparrow.AppServices;
import com.sparrowwallet.sparrow.TestHome;
import com.sparrowwallet.sparrow.net.esplora.EsploraServerRpc;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The connection state kept per coin and how code finds its own: by the coin its thread is scoped to, by the focused coin on the application
 * thread only, and not at all on any other thread without a scope. The failure this guards against is a wallet reading what another chain's
 * server said. Dogecoin and Dingocoin share a genesis block and every legacy script hash, so such a read is well formed and wrong.
 */
public class CoinConnectionsTest {
    private static final String SCRIPT_HASH = "0000000000000000000000000000000000000000000000000000000000000001";
    private static final String STATUS = "aa00000000000000000000000000000000000000000000000000000000000000";

    //Mainnet height 32248, used only as a header that parses
    private static final BlockHeader HEADER = new BlockHeader(Utils.hexToBytes(
            "0100000062f481d3ac76c0464800c12b32a724aa05b85aefb735f104407c7643000000004b7a6e15f0331c1619d739d5ddbfedc10208b09c7e44543a7f8450a6cb13049d57e03a4bffff001deada8502"));

    @TempDir
    private static Path tempHome;
    private static TestHome testHome;

    @BeforeAll
    public static void setUpAll() {
        //A transport reads its timeouts from the configuration, which must not be the developer's own
        testHome = TestHome.use(tempHome);
    }

    @AfterAll
    public static void tearDownAll() {
        testHome.restore();
    }

    @BeforeEach
    public void setUp() {
        CoinConnections.clear();
    }

    @AfterEach
    public void tearDown() {
        CoinConnections.clear();
    }

    @Test
    public void aLookupTakesTheConnectionOfTheCoinTheThreadIsScopedTo() {
        CoinConnection dogecoin = CoinConnections.open(Coin.DOGECOIN);

        Coin previous = Coin.beginScope(Coin.DOGECOIN);
        try {
            assertEquals(Coin.DOGECOIN, CoinConnections.currentCoin());
            assertSame(dogecoin, CoinConnections.current());
            assertSame(dogecoin, ElectrumServer.conn());
            assertSame(dogecoin, CoinConnections.get(Coin.DOGECOIN));
            assertEquals(Coin.DOGECOIN, dogecoin.getCoin());
        } finally {
            Coin.endScope(previous);
        }
    }

    @Test
    public void aCoinWithNoConnectionHasEmptyStateThatIsNotRegistered() {
        CoinConnections.open(Coin.DOGECOIN);

        Coin previous = Coin.beginScope(Coin.LITECOIN);
        try {
            CoinConnection unconnected = CoinConnections.current();
            assertEquals(Coin.LITECOIN, unconnected.getCoin());
            assertNull(unconnected.transport);
            assertNull(CoinConnections.get(Coin.LITECOIN));
            //Nothing is kept for a coin that is not connected, so each lookup starts from nothing
            assertNotSame(unconnected, CoinConnections.current());
            assertFalse(ElectrumServer.isConnected());
        } finally {
            Coin.endScope(previous);
        }
    }

    /**
     * Several coins are connected at once: the registry holds an entry for each, and opening one leaves the others as they are. The entry of
     * a coin is kept however often it is opened, which is every reconnection to its server.
     */
    @Test
    public void openingTheConnectionOfACoinLeavesTheEntryOfAnother() {
        CoinConnection litecoin = CoinConnections.open(Coin.LITECOIN);
        assertSame(litecoin, CoinConnections.open(Coin.LITECOIN));

        CoinConnection dogecoin = CoinConnections.open(Coin.DOGECOIN);
        assertNotSame(litecoin, dogecoin);
        assertSame(litecoin, CoinConnections.get(Coin.LITECOIN));
        assertSame(dogecoin, CoinConnections.get(Coin.DOGECOIN));
        assertEquals(2, CoinConnections.all().size());

        assertSame(litecoin, CoinConnections.open(Coin.LITECOIN));
    }

    /**
     * A coin that is no longer to be connected is forgotten on its own. Coming back to it starts from nothing: what its server said before
     * is not carried over.
     */
    @Test
    public void forgettingTheConnectionOfACoinLeavesTheEntryOfAnother() {
        CoinConnection litecoin = CoinConnections.open(Coin.LITECOIN);
        CoinConnection dogecoin = CoinConnections.open(Coin.DOGECOIN);
        litecoin.retrievedScriptHashes.put(SCRIPT_HASH, STATUS);
        dogecoin.retrievedScriptHashes.put(SCRIPT_HASH, STATUS);

        ElectrumServer.forgetConnection(Coin.DOGECOIN);

        assertNull(CoinConnections.get(Coin.DOGECOIN));
        assertSame(litecoin, CoinConnections.get(Coin.LITECOIN));
        assertEquals(STATUS, litecoin.retrievedScriptHashes.get(SCRIPT_HASH));

        CoinConnection reopened = CoinConnections.open(Coin.DOGECOIN);
        assertNotSame(dogecoin, reopened);
        assertTrue(reopened.retrievedScriptHashes.isEmpty());

        //Forgetting a coin that has no connection, or no coin at all, changes nothing
        ElectrumServer.forgetConnection(Coin.PEPECOIN);
        ElectrumServer.forgetConnection(null);
        assertEquals(2, CoinConnections.all().size());
    }

    /**
     * Closing the connection of one coin closes that one alone. The connection of another coin stays open with its transport, and so does
     * what it holds, from whatever thread the close is asked.
     */
    @Test
    public void closingTheConnectionOfOneCoinLeavesAnotherOpen() throws ServerException {
        CoinConnection litecoin = CoinConnections.open(Coin.LITECOIN);
        TcpTransport litecoinTransport = new TcpTransport(HostAndPort.fromParts("localhost", 1));
        litecoin.transport = litecoinTransport;
        litecoin.connectedCoin = Coin.LITECOIN;

        CoinConnection dogecoin = CoinConnections.open(Coin.DOGECOIN);
        dogecoin.transport = new TcpTransport(HostAndPort.fromParts("localhost", 2));
        dogecoin.connectedCoin = Coin.DOGECOIN;
        dogecoin.retrievedScriptHashes.put(SCRIPT_HASH, STATUS);

        //Asked on a thread that acts for the coin that stays open, as on the application thread with that coin in front
        Coin previous = Coin.beginScope(Coin.LITECOIN);
        try {
            ElectrumServer.closeConnection(Coin.DOGECOIN);
        } finally {
            Coin.endScope(previous);
        }

        assertNull(dogecoin.transport);
        assertNull(dogecoin.connectedCoin);
        assertSame(dogecoin, CoinConnections.get(Coin.DOGECOIN));
        assertEquals(STATUS, dogecoin.retrievedScriptHashes.get(SCRIPT_HASH));

        assertSame(litecoinTransport, litecoin.transport);
        assertEquals(Coin.LITECOIN, litecoin.connectedCoin);
        assertEquals(Coin.LITECOIN, ElectrumServer.getConnectedCoin());

        //A coin with no connection has nothing to close
        ElectrumServer.closeConnection(Coin.PEPECOIN);
        ElectrumServer.closeConnection((Coin)null);
        assertSame(litecoinTransport, litecoin.transport);
    }

    /**
     * With several coins connected there is no one connected coin to give, and none is picked: a caller with a coin asks about that coin.
     */
    @Test
    public void withSeveralCoinsConnectedNoOneCoinIsGivenAsTheConnectedOne() {
        CoinConnection litecoin = CoinConnections.open(Coin.LITECOIN);
        litecoin.connectedCoin = Coin.LITECOIN;
        assertEquals(Coin.LITECOIN, CoinConnections.getConnectedCoin());
        assertEquals(java.util.Set.of(Coin.LITECOIN), CoinConnections.getConnectedCoins());

        CoinConnection dogecoin = CoinConnections.open(Coin.DOGECOIN);
        //Registered, but its server has not answered yet
        assertEquals(Coin.LITECOIN, CoinConnections.getConnectedCoin());

        dogecoin.connectedCoin = Coin.DOGECOIN;
        assertNull(CoinConnections.getConnectedCoin());
        assertEquals(java.util.Set.of(Coin.LITECOIN, Coin.DOGECOIN), CoinConnections.getConnectedCoins());
    }

    /**
     * Dogecoin and Dingocoin share a genesis block and are different chains. Each has its own connection, registered under its coin, and the
     * same script hash and the same height are kept apart on the two while both are connected.
     */
    @Test
    public void dogecoinAndDingocoinConnectedTogetherKeepWhatTheirServersSaidApart() {
        CoinConnection dogecoin = CoinConnections.open(Coin.DOGECOIN);
        CoinConnection dingocoin = CoinConnections.open(Coin.DINGOCOIN);
        assertNotSame(dogecoin, dingocoin);

        String dingocoinStatus = "bb00000000000000000000000000000000000000000000000000000000000000";
        Coin previous = Coin.beginScope(Coin.DOGECOIN);
        try {
            ElectrumServer.updateSubscribedScriptHashStatus(SCRIPT_HASH, STATUS);
            ElectrumServer.updateRetrievedBlockHeaders(100, HEADER);
        } finally {
            Coin.endScope(previous);
        }

        previous = Coin.beginScope(Coin.DINGOCOIN);
        try {
            assertSame(dingocoin, ElectrumServer.conn());
            assertNull(ElectrumServer.getSubscribedScriptHashStatus(SCRIPT_HASH));
            assertNull(ElectrumServer.getRetrievedBlockHash(100));
            ElectrumServer.updateSubscribedScriptHashStatus(SCRIPT_HASH, dingocoinStatus);
            assertEquals(dingocoinStatus, ElectrumServer.getSubscribedScriptHashStatus(SCRIPT_HASH));
        } finally {
            Coin.endScope(previous);
        }

        previous = Coin.beginScope(Coin.DOGECOIN);
        try {
            assertSame(dogecoin, ElectrumServer.conn());
            assertEquals(STATUS, ElectrumServer.getSubscribedScriptHashStatus(SCRIPT_HASH));
            assertEquals(HEADER.getHash(), ElectrumServer.getRetrievedBlockHash(100));
        } finally {
            Coin.endScope(previous);
        }

        assertNull(ElectrumServer.getRetrievedBlockHash(Coin.DINGOCOIN, 100));
        assertEquals(HEADER.getHash(), ElectrumServer.getRetrievedBlockHash(Coin.DOGECOIN, 100));

        //A change the Dogecoin server reports is not one on Dingocoin's connection, though the script hash is the same on both
        assertTrue(ElectrumServer.ConnectionService.isOwnHistoryChange(Coin.DOGECOIN, Coin.DOGECOIN));
        assertFalse(ElectrumServer.ConnectionService.isOwnHistoryChange(Coin.DOGECOIN, Coin.DINGOCOIN));
        assertFalse(ElectrumServer.ConnectionService.isOwnHistoryChange(Coin.DINGOCOIN, Coin.DOGECOIN));
        assertFalse(ElectrumServer.ConnectionService.isOwnHistoryChange(null, Coin.DOGECOIN));

        //Nor is its tip or its disconnection the Dingocoin header sync's
        assertTrue(ElectrumServer.HeaderSyncService.isOwnEvent(Coin.DOGECOIN, Coin.DOGECOIN));
        assertFalse(ElectrumServer.HeaderSyncService.isOwnEvent(Coin.DINGOCOIN, Coin.DOGECOIN));
        assertTrue(ElectrumServer.HeaderSyncService.isOwnEvent(null, Coin.DOGECOIN));
    }

    /**
     * The bridge to the user's own node and its address are one each for the app, so one coin at a time is connected to its own node. A
     * second coin set to its own node is refused, not handed the bridge of the first.
     */
    @Test
    public void oneCoinAtATimeIsConnectedToItsOwnNode() {
        assertTrue(ElectrumServer.claimsCore(null, Coin.LITECOIN));
        assertTrue(ElectrumServer.claimsCore(Coin.LITECOIN, Coin.LITECOIN));
        assertFalse(ElectrumServer.claimsCore(Coin.LITECOIN, Coin.DOGECOIN));
        assertFalse(ElectrumServer.claimsCore(Coin.DOGECOIN, Coin.DINGOCOIN));
    }

    /**
     * The verified header store is a file named for a height, in a directory that every coin shares. That is safe only while no coin verifies
     * headers, which is so today: the store is never loaded. Whoever turns header verification on for a coin must first give each coin its
     * own store, or two connected coins would write one file. This fails then, as the reminder.
     */
    @Test
    public void noCoinVerifiesHeadersSoTheSharedHeaderStoreIsNeverLoaded() {
        for(Coin coin : Coin.values()) {
            Coin previous = Coin.beginScope(coin);
            try {
                assertFalse(Network.get().supportsHeaderVerification(), coin.getName());
                assertFalse(ElectrumServer.isVerifyingTransactions(), coin.getName());
            } finally {
                Coin.endScope(previous);
            }
        }
    }

    /**
     * A task of a coin that has no connection is told so without touching the connections of the coins that have one.
     */
    @Test
    public void aTaskOfACoinWithNoConnectionIsRefusedWhileOthersAreConnected() {
        CoinConnection litecoin = CoinConnections.open(Coin.LITECOIN);
        litecoin.transport = new TcpTransport(HostAndPort.fromParts("localhost", 1));
        litecoin.connectedCoin = Coin.LITECOIN;
        CoinConnection dogecoin = CoinConnections.open(Coin.DOGECOIN);
        dogecoin.transport = new TcpTransport(HostAndPort.fromParts("localhost", 2));
        dogecoin.connectedCoin = Coin.DOGECOIN;

        Coin previous = Coin.beginScope(Coin.DINGOCOIN);
        try {
            assertThrows(OtherCoinConnectionException.class, () -> new ElectrumServer().getServerVersion());
            assertFalse(ElectrumServer.isConnectedTo(Coin.DINGOCOIN));
            assertNull(CoinConnections.get(Coin.DINGOCOIN));
        } finally {
            Coin.endScope(previous);
        }

        assertEquals(2, CoinConnections.all().size());
    }

    @Test
    public void whatOneCoinsServerSaidIsNotSeenUnderAnotherCoin() {
        CoinConnections.open(Coin.DOGECOIN);

        Coin previous = Coin.beginScope(Coin.DOGECOIN);
        try {
            ElectrumServer.updateSubscribedScriptHashStatus(SCRIPT_HASH, STATUS);
            ElectrumServer.updateRetrievedBlockHeaders(100, HEADER);
            assertEquals(STATUS, ElectrumServer.getSubscribedScriptHashStatus(SCRIPT_HASH));
            assertEquals(HEADER.getHash(), ElectrumServer.getRetrievedBlockHash(100));
        } finally {
            Coin.endScope(previous);
        }

        //The same script hash and the same height on a chain that shares Dogecoin's genesis block
        previous = Coin.beginScope(Coin.DINGOCOIN);
        try {
            assertNull(ElectrumServer.getSubscribedScriptHashStatus(SCRIPT_HASH));
            assertTrue(ElectrumServer.getSubscribedScriptHashes().isEmpty());
            assertNull(ElectrumServer.getRetrievedBlockHash(100));

            //Dingocoin has no connection, so what is recorded for it is not kept, and above all does not land on Dogecoin's
            ElectrumServer.updateSubscribedScriptHashStatus(SCRIPT_HASH, null);
            ElectrumServer.getSubscribedScriptHashes().clear();
        } finally {
            Coin.endScope(previous);
        }

        assertNull(ElectrumServer.getRetrievedBlockHash(Coin.DINGOCOIN, 100));
        assertEquals(HEADER.getHash(), ElectrumServer.getRetrievedBlockHash(Coin.DOGECOIN, 100));
        previous = Coin.beginScope(Coin.DOGECOIN);
        try {
            assertEquals(STATUS, ElectrumServer.getSubscribedScriptHashStatus(SCRIPT_HASH));
        } finally {
            Coin.endScope(previous);
        }
    }

    @Test
    public void aTaskOfAnotherCoinIsToldWhichCoinIsConnected() {
        CoinConnection litecoin = CoinConnections.open(Coin.LITECOIN);
        litecoin.transport = new TcpTransport(HostAndPort.fromParts("localhost", 1));
        litecoin.connectedCoin = Coin.LITECOIN;

        Coin previous = Coin.beginScope(Coin.DOGECOIN);
        try {
            OtherCoinConnectionException e = assertThrows(OtherCoinConnectionException.class, () -> new ElectrumServer().getServerVersion());
            assertEquals("Connected to " + Coin.LITECOIN.getCapitalizedName() + ", not " + Coin.DOGECOIN.getCapitalizedName(), e.getMessage());
            assertFalse(ElectrumServer.isConnected());
            assertFalse(ElectrumServer.isConnectedTo(Coin.DOGECOIN));
            //Asked of the registry, whatever coin the caller acts for: it is what the caller compares its coin against
            assertEquals(Coin.LITECOIN, ElectrumServer.getConnectedCoin());
            //Nothing was registered for the coin that asked
            assertNull(CoinConnections.get(Coin.DOGECOIN));
        } finally {
            Coin.endScope(previous);
        }
    }

    @Test
    public void withNoConnectionAtAllATaskIsToldItIsNotConnected() {
        Coin previous = Coin.beginScope(Coin.DOGECOIN);
        try {
            ServerException e = assertThrows(ServerException.class, () -> new ElectrumServer().getServerVersion());
            assertFalse(e instanceof OtherCoinConnectionException);
            assertEquals("Not connected to a server", e.getMessage());
            assertNull(ElectrumServer.getConnectedCoin());
        } finally {
            Coin.endScope(previous);
        }
    }

    /**
     * Closing resets what belongs to the socket and nothing else, and the entry stays: a reconnection to the same coin's server must not fetch
     * every history again.
     */
    @Test
    public void closingTheConnectionKeepsItsEntryAndWhatItsServerSaid() throws ServerException {
        CoinConnection litecoin = CoinConnections.open(Coin.LITECOIN);
        litecoin.transport = new TcpTransport(HostAndPort.fromParts("localhost", 1));
        litecoin.connectedCoin = Coin.LITECOIN;
        litecoin.retrievedScriptHashes.put(SCRIPT_HASH, STATUS);

        //From a thread acting for another coin, as when the focus has already moved on
        Coin previous = Coin.beginScope(Coin.DOGECOIN);
        try {
            ElectrumServer.closeActiveConnection();
        } finally {
            Coin.endScope(previous);
        }

        assertNull(litecoin.transport);
        assertNull(litecoin.connectedCoin);
        assertNull(ElectrumServer.getConnectedCoin());
        assertSame(litecoin, CoinConnections.get(Coin.LITECOIN));
        assertEquals(STATUS, litecoin.retrievedScriptHashes.get(SCRIPT_HASH));
    }

    @Test
    public void onTheApplicationThreadALookupWithNoScopeTakesTheFocusedCoin() {
        assertEquals(Coin.PEPECOIN, CoinConnections.resolve(null, true, Coin.PEPECOIN, () -> "unused"));
    }

    @Test
    public void aScopeIsTakenBeforeTheFocusedCoinOnAnyThread() {
        assertEquals(Coin.DOGECOIN, CoinConnections.resolve(Coin.DOGECOIN, true, Coin.PEPECOIN, () -> "unused"));
        assertEquals(Coin.DOGECOIN, CoinConnections.resolve(Coin.DOGECOIN, false, Coin.PEPECOIN, () -> "unused"));
    }

    @Test
    public void offTheApplicationThreadTheFocusedCoinIsNeverUsed() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> CoinConnections.resolve(null, false, Coin.PEPECOIN, () -> "Wallet.sync(Wallet.java:1)"));
        assertTrue(e.getMessage().contains("Wallet.sync(Wallet.java:1)"), e.getMessage());
        assertTrue(e.getMessage().contains(Thread.currentThread().getName()), e.getMessage());
    }

    /**
     * The focused coin has a connection here, and a background thread with no scope is still not handed it: the error names the entry point
     * that was asked and what asked it.
     */
    @Test
    public void aConnectionLookupWithNoCoinOnABackgroundThreadFailsNamingTheCaller() throws InterruptedException {
        CoinConnections.open(Coin.getGlobal());

        IllegalStateException e = assertInstanceOf(IllegalStateException.class, onBackgroundThread("NoScopeConnection", CoinConnectionsTest::askWhetherConnected));
        assertTrue(e.getMessage().contains("NoScopeConnection"), e.getMessage());
        assertTrue(e.getMessage().contains("ElectrumServer.isConnected("), e.getMessage());
        assertTrue(e.getMessage().contains("called from CoinConnectionsTest.askWhetherConnected("), e.getMessage());
    }

    @Test
    public void aRequestWithNoCoinOnABackgroundThreadFailsBeforeAnyTransportIsUsed() throws InterruptedException {
        CoinConnection focused = CoinConnections.open(Coin.getGlobal());
        focused.transport = new TcpTransport(HostAndPort.fromParts("localhost", 1));
        focused.connectedCoin = Coin.getGlobal();

        //Not a ServerException: nothing is wrong with the server, the caller has not said which chain it is working for
        IllegalStateException e = assertInstanceOf(IllegalStateException.class, onBackgroundThread("NoScopeRequest", CoinConnectionsTest::askServerVersion));
        assertTrue(e.getMessage().contains("NoScopeRequest"), e.getMessage());
        assertTrue(e.getMessage().contains("ElectrumServer."), e.getMessage());
    }

    @Test
    public void aTipLookupWithNoCoinOnABackgroundThreadFailsNamingTheCaller() throws InterruptedException {
        IllegalStateException e = assertInstanceOf(IllegalStateException.class, onBackgroundThread("NoScopeTip", CoinConnectionsTest::askCurrentHeight));
        assertTrue(e.getMessage().contains("NoScopeTip"), e.getMessage());
        assertTrue(e.getMessage().contains("AppServices.getCurrentBlockHeight("), e.getMessage());
        assertTrue(e.getMessage().contains("called from CoinConnectionsTest.askCurrentHeight("), e.getMessage());
    }

    @Test
    public void aBackgroundThreadWithAScopeLooksUpItsOwnCoin() throws InterruptedException {
        CoinConnection dogecoin = CoinConnections.open(Coin.DOGECOIN);
        AtomicReference<CoinConnection> found = new AtomicReference<>();

        Throwable thrown = onBackgroundThread("ScopedLookup", () -> {
            Coin previous = Coin.beginScope(Coin.DOGECOIN);
            try {
                found.set(ElectrumServer.conn());
                AppServices.getCurrentBlockHeight();
            } finally {
                Coin.endScope(previous);
            }
        });

        assertNull(thrown);
        assertSame(dogecoin, found.get());
    }

    /**
     * A coin whose onion server could not be reached through the proxy leaves it for the app's own Tor. Only that coin does, since the proxy
     * setting is shared by every coin, and only while the proxy is the one that failed: another proxy is tried.
     */
    @Test
    public void aCoinLeavesAFailedProxyForTorOnItsOwnWhileTheProxyIsTheSame() {
        String proxy = "127.0.0.1:9050";
        assertFalse(CoinConnections.isFallenBackToTor(Coin.DOGECOIN, proxy));

        CoinConnections.fallBackToTor(Coin.DOGECOIN, proxy);
        assertTrue(CoinConnections.isFallenBackToTor(Coin.DOGECOIN, proxy));
        assertFalse(CoinConnections.isFallenBackToTor(Coin.DINGOCOIN, proxy));
        assertFalse(CoinConnections.isFallenBackToTor(Coin.LITECOIN, proxy));
        assertFalse(CoinConnections.isFallenBackToTor(Coin.DOGECOIN, "127.0.0.1:9150"));
        assertFalse(CoinConnections.isFallenBackToTor(Coin.DOGECOIN, null));
        assertFalse(CoinConnections.isFallenBackToTor(null, proxy));

        //Kept when the coin is no longer connected and its connection state is forgotten
        CoinConnections.open(Coin.DOGECOIN);
        CoinConnections.open(Coin.LITECOIN);
        ElectrumServer.forgetConnection(Coin.DOGECOIN);
        assertNull(CoinConnections.get(Coin.DOGECOIN));
        assertTrue(CoinConnections.isFallenBackToTor(Coin.DOGECOIN, proxy));

        CoinConnections.clear();
        assertFalse(CoinConnections.isFallenBackToTor(Coin.DOGECOIN, proxy));
    }

    /**
     * A new block of a web server coin starts a history poll, and whether a coin's server is one is asked of that coin's own connection by name.
     * No scope is needed, and the coin in front is not consulted: the question is asked on a thread that has neither.
     */
    @Test
    public void whetherAConnectionIsPolledIsAskedOfTheNamedCoin() throws InterruptedException {
        CoinConnection pepecoin = CoinConnections.open(Coin.PEPECOIN);
        Coin previous = Coin.beginScope(Coin.PEPECOIN);
        try {
            pepecoin.electrumServerRpc = new EsploraServerRpc("https://esplora.invalid/api");
        } finally {
            Coin.endScope(previous);
        }

        Throwable thrown = onBackgroundThread("PolledLookup", () -> {
            assertTrue(ElectrumServer.isPollingBackend(Coin.PEPECOIN));
            assertFalse(ElectrumServer.isPollingBackend(Coin.LITECOIN));
            assertFalse(ElectrumServer.isPollingBackend(null));
        });
        assertNull(thrown);
    }

    @Test
    public void aTransportNamesTheCoinItWasOpenedFor() {
        TcpTransport transport = new TcpTransport(HostAndPort.fromParts("localhost", 1));
        assertNull(transport.getCoin());

        transport.setCoin(Coin.DINGOCOIN);
        assertEquals(Coin.DINGOCOIN, transport.getCoin());
    }

    private static void askWhetherConnected() {
        ElectrumServer.isConnected();
    }

    private static void askServerVersion() {
        try {
            new ElectrumServer().getServerVersion();
        } catch(ServerException e) {
            throw new AssertionError("The lookup must fail before the server is asked", e);
        }
    }

    private static void askCurrentHeight() {
        AppServices.getCurrentBlockHeight();
    }

    /** Runs the work on a new thread, which has no coin scope and is not the application thread, and returns what it threw, or null. */
    private static Throwable onBackgroundThread(String name, Runnable work) throws InterruptedException {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread thread = new Thread(() -> {
            try {
                work.run();
            } catch(Throwable t) {
                thrown.set(t);
            }
        }, name);
        thread.setDaemon(true);
        thread.start();
        thread.join(30000);
        assertFalse(thread.isAlive(), "the lookup did not return");
        return thrown.get();
    }
}
