package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.wallet.BlockTransactionHashIndex;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.MnemonicException;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.drongo.wallet.WalletNode;
import com.sparrowwallet.sparrow.SparrowWallet;
import com.sparrowwallet.sparrow.io.Config;
import com.sparrowwallet.sparrow.net.esplora.EsploraServerRpc;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * A read of a wallet's whole history ends by asking whether every used address now has another history than the wallet holds, which is taken
 * for another wallet altogether (a wrong passphrase): the wallet is backed up, emptied and read again. A wallet with one used address meets
 * that with a single address, so anything that takes away what the server said of it while the read is being made empties the wallet.
 * <p>
 * A coin's connection that is made again forgets what its server said of every address. A read that is in flight then finds nothing said of
 * the addresses it has asked of already, which is not the server saying their history is another.
 */
public class HistoryReadInterruptedTest {
    private static final String TXID = "aa".repeat(32);

    //The app's log keeps a file open in the home folder, which Windows will not let JUnit delete
    @TempDir(cleanup = CleanupMode.NEVER)
    private static Path tempHome;

    private Network previousNetwork;
    private ServerType previousServerType;
    private Coin scope;
    private HttpServer http;
    private CoinConnection connection;

    private final Map<String, String> histories = new ConcurrentHashMap<>();
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    //Called with each address as the server is asked of it, before it answers
    private volatile Consumer<String> onAsked = address -> {};

    @BeforeAll
    public static void setUpAll() {
        System.setProperty(SparrowWallet.APP_HOME_PROPERTY, tempHome.toString());
    }

    @AfterAll
    public static void tearDownAll() {
        System.clearProperty(SparrowWallet.APP_HOME_PROPERTY);
    }

    @BeforeEach
    public void setUp() throws Exception {
        previousNetwork = Network.get();
        Network.set(Network.MAINNET);
        scope = Coin.beginScope(Coin.PEPECOIN);
        previousServerType = Config.get().getServerType();
        Config.get().setServerType(ServerType.PUBLIC_ELECTRUM_SERVER);

        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String address = path.startsWith("/address/") && path.endsWith("/txs") ? path.substring("/address/".length(), path.length() - "/txs".length()) : null;
            if(address != null) {
                asked.add(address);
                onAsked.accept(address);
            }

            byte[] body = (address == null ? "not found" : histories.getOrDefault(address, "[]")).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(address == null ? 404 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        http.start();

        CoinConnections.clear();
        connection = TestConnection.get();
        connection.electrumServerRpc = new EsploraServerRpc("http://127.0.0.1:" + http.getAddress().getPort());
        connection.connectedCoin = Coin.PEPECOIN;
        connection.esploraConnected = true;
        connection.serverCapability = null;
    }

    @AfterEach
    public void tearDown() {
        http.stop(0);
        CoinConnections.clear();
        Config.get().setServerType(previousServerType);
        Coin.endScope(scope);
        Network.set(previousNetwork);
    }

    @Test
    public void aReadOfAWalletTheServerAgreesWithChangesNothing() throws Exception {
        Wallet wallet = walletWithOneUsedAddress();

        Assertions.assertTrue(new ElectrumServer().fetchAndCalculateHistory(wallet, null, null));
        Assertions.assertEquals(1, usedNode(wallet).getTransactionOutputs().size());

        //A poll, as a wallet on a web server makes for a new block
        ElectrumServer.forgetSubscribedScriptHashes(wallet);
        Assertions.assertTrue(new ElectrumServer().fetchAndCalculateHistory(wallet, null, null));
        Assertions.assertEquals(1, usedNode(wallet).getTransactionOutputs().size());
    }

    @Test
    public void aConnectionMadeAgainDuringAReadDoesNotSayTheHistoryIsAnother() throws Exception {
        Wallet wallet = walletWithOneUsedAddress();
        Assertions.assertTrue(new ElectrumServer().fetchAndCalculateHistory(wallet, null, null));

        //The read asks of the receive addresses, then of the change addresses. The connection is made again between the two, which forgets what
        //the server said of every address, as ConnectionService does where it connects
        String firstChangeAddress = wallet.getAddress(wallet.getNode(KeyPurpose.CHANGE).getChildren().iterator().next()).toString();
        onAsked = address -> {
            if(address.equals(firstChangeAddress)) {
                ElectrumServer.forgetSubscriptions(connection);
            }
        };

        ElectrumServer.forgetSubscribedScriptHashes(wallet);
        asked.clear();
        Assertions.assertDoesNotThrow(() -> new ElectrumServer().fetchAndCalculateHistory(wallet, null, null),
                "nothing said of an address is not the server saying its history is another");
        Assertions.assertTrue(asked.contains(firstChangeAddress), "the read was in flight when the connection was made again");
        Assertions.assertEquals(1, usedNode(wallet).getTransactionOutputs().size(), "the wallet keeps what it holds");

        //The read the new connection starts asks of every address again, and finds the wallet as the server has it
        onAsked = address -> {};
        asked.clear();
        Assertions.assertTrue(new ElectrumServer().fetchAndCalculateHistory(wallet, null, null));
        Assertions.assertTrue(asked.contains(wallet.getAddress(usedNode(wallet)).toString()), "the used address is asked of again");
        Assertions.assertEquals(1, usedNode(wallet).getTransactionOutputs().size());
    }

    @Test
    public void aChangeToAnotherServerDuringAReadDoesNotSayTheHistoryIsAnother() throws Exception {
        Wallet wallet = walletWithOneUsedAddress();
        Assertions.assertTrue(new ElectrumServer().fetchAndCalculateHistory(wallet, null, null));

        //Changing server forgets what was retrieved from the last one, before the new connection forgets what it said. A read that ends between
        //the two finds a status on record for the used address and none retrieved for it
        String firstChangeAddress = wallet.getAddress(wallet.getNode(KeyPurpose.CHANGE).getChildren().iterator().next()).toString();
        onAsked = address -> {
            if(address.equals(firstChangeAddress)) {
                ElectrumServer.clearPreviousServerState(connection);
            }
        };

        ElectrumServer.forgetSubscribedScriptHashes(wallet);
        Assertions.assertDoesNotThrow(() -> new ElectrumServer().fetchAndCalculateHistory(wallet, null, null),
                "nothing retrieved for an address is not the server saying its history is another");
        Assertions.assertEquals(1, usedNode(wallet).getTransactionOutputs().size(), "the wallet keeps what it holds");

        //The read the new connection starts finds the wallet as the server has it
        onAsked = address -> {};
        ElectrumServer.forgetSubscriptions(connection);
        Assertions.assertTrue(new ElectrumServer().fetchAndCalculateHistory(wallet, null, null));
        Assertions.assertEquals(1, usedNode(wallet).getTransactionOutputs().size());
    }

    private static WalletNode usedNode(Wallet wallet) {
        return new ArrayList<>(wallet.getNode(KeyPurpose.RECEIVE).getChildren()).get(1);
    }

    private Wallet walletWithOneUsedAddress() throws MnemonicException {
        Wallet wallet = new Wallet("one used address");
        wallet.setCoin(Coin.PEPECOIN);
        wallet.setPolicyType(PolicyType.SINGLE_HD);
        wallet.setScriptType(ScriptType.P2PKH);
        DeterministicSeed seed = new DeterministicSeed(Utils.hexToBytes(String.format("%032x", 7)), "", 0);
        Keystore keystore = Keystore.fromSeed(seed, PolicyType.SINGLE_HD, ScriptType.P2PKH.getDefaultDerivation());
        keystore.setLabel("Keystore");
        wallet.getKeystores().add(keystore);
        wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, ScriptType.P2PKH, wallet.getKeystores(), null));
        wallet.getNode(KeyPurpose.RECEIVE).fillToIndex(2);
        wallet.getNode(KeyPurpose.CHANGE).fillToIndex(2);

        //One payment, which the wallet holds and the server reports alike
        WalletNode used = usedNode(wallet);
        used.updateTransactionOutputs(wallet, Set.of(new BlockTransactionHashIndex(Sha256Hash.wrap(TXID), 100, new Date(1700000000000L), 1000L, 0, 250_00000000L)));
        histories.put(wallet.getAddress(used).toString(),
                "[{\"txid\":\"" + TXID + "\",\"status\":{\"confirmed\":true,\"block_height\":100,\"block_hash\":\"" + "bb".repeat(32) + "\",\"block_time\":1700000000},\"fee\":1000,\"vout\":[]}]");
        return wallet;
    }
}
