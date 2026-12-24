package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.sparrow.io.Config;
import com.sparrowwallet.sparrow.io.Server;
import com.sparrowwallet.sparrow.net.ServerType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the wallet says of a connection: that the server's confirmations are not checked, for every server but a coin node of the user's own, and
 * of the coin whose server is named.
 */
@ExtendWith(TestCoinScope.class)
public class ConnectedStatusTest {
    private static final String NOT_CHECKED = ". Confirmations are not checked by the wallet.";
    private static final Server ELECTRUM = new Server("ssl://electrum.example.com:50002");
    private static final Server ESPLORA = new Server("https://esplora.example.com");
    private static final Server NODE = new Server("http://127.0.0.1:9332");

    private record Settings(ServerType type, Server electrumServer, Server coreServer) {}

    @TempDir
    private static Path tempHome;
    private static TestHome testHome;

    private final Coin inFront = Coin.getGlobal();
    private final Coin behind = inFront == Coin.DOGECOIN ? Coin.LITECOIN : Coin.DOGECOIN;
    private Settings inFrontBefore;
    private Settings behindBefore;

    @BeforeAll
    public static void setUpAll() {
        testHome = TestHome.use(tempHome);
    }

    @AfterAll
    public static void tearDownAll() {
        testHome.restore();
    }

    @BeforeEach
    public void setUp() {
        Network.set(Network.MAINNET);
        inFrontBefore = getSettings(inFront);
        behindBefore = getSettings(behind);
    }

    @AfterEach
    public void tearDown() {
        set(inFront, inFrontBefore);
        set(behind, behindBefore);
        Network.set(null);
    }

    private static Settings getSettings(Coin coin) {
        return AppServices.forCoin(coin, () -> new Settings(Config.get().getServerType(), Config.get().getElectrumServer(), Config.get().getCoreServer()));
    }

    private static void set(Coin coin, Settings settings) {
        AppServices.forCoin(coin, () -> {
            Config.get().setServerType(settings.type());
            Config.get().setElectrumServer(settings.electrumServer());
            Config.get().setCoreServer(settings.coreServer());
            return null;
        });
    }

    private static void useServer(Coin coin, Server server) {
        set(coin, new Settings(ServerType.ELECTRUM_SERVER, server, null));
    }

    private static void useNode(Coin coin) {
        set(coin, new Settings(ServerType.BITCOIN_CORE, null, NODE));
    }

    @Test
    public void electrumAndEsploraServersGetTheSameWords() {
        for(Coin coin : List.of(inFront, behind)) {
            for(Server server : List.of(ELECTRUM, ESPLORA)) {
                useServer(coin, server);
                assertEquals("Connected to " + server.getUrl() + " at height 3229864" + NOT_CHECKED, AppServices.connectedStatus(coin, 3229864));
                assertEquals("Connected to " + server.getUrl() + " at height 3229864\n" + AppServices.SERVER_TRUSTED_MESSAGE, AppServices.connectedTooltip(coin, 3229864));
            }
        }
    }

    @Test
    public void publicServerGetsTheWordsBesideItsOwnWarning() {
        AppServices.forCoin(inFront, () -> {
            Config.get().setServerType(ServerType.PUBLIC_ELECTRUM_SERVER);
            return null;
        });
        assertTrue(AppServices.connectedStatus(inFront, 1).endsWith(" at height 1" + NOT_CHECKED));
        String tooltip = AppServices.connectedTooltip(inFront, 1);
        assertTrue(tooltip.contains(AppServices.SERVER_TRUSTED_MESSAGE));
        assertTrue(tooltip.contains("Warning! You are connected to a public server"));
    }

    @Test
    public void ownNodeGetsNoWords() {
        useNode(inFront);
        assertEquals("Connected to " + NODE.getUrl() + " at height 5", AppServices.connectedStatus(inFront, 5));
        assertEquals("Connected to " + NODE.getUrl() + " at height 5", AppServices.connectedTooltip(inFront, 5));
    }

    @Test
    public void eachCoinIsToldOfItsOwnServer() {
        useNode(inFront);
        useServer(behind, ELECTRUM);
        assertFalse(AppServices.connectedStatus(inFront, 5).contains(NOT_CHECKED));
        assertFalse(AppServices.connectedStatus(null, 5).contains(NOT_CHECKED));
        assertEquals("Connected to " + ELECTRUM.getUrl() + " at height 7" + NOT_CHECKED, AppServices.connectedStatus(behind, 7));

        useServer(inFront, ESPLORA);
        useNode(behind);
        assertEquals("Connected to " + ESPLORA.getUrl() + " at height 5" + NOT_CHECKED, AppServices.connectedStatus(null, 5));
        assertFalse(AppServices.connectedStatus(behind, 7).contains(NOT_CHECKED));
    }

    @Test
    public void wordsFollowTheServer() {
        useServer(inFront, ELECTRUM);
        assertTrue(AppServices.connectedStatus(inFront, 5).endsWith(NOT_CHECKED));
        useNode(inFront);
        assertFalse(AppServices.connectedStatus(inFront, 5).endsWith(NOT_CHECKED));
        useServer(inFront, ESPLORA);
        assertTrue(AppServices.connectedStatus(inFront, 5).endsWith(NOT_CHECKED));
    }
}
