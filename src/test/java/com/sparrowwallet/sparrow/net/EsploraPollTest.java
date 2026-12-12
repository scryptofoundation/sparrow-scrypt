package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.wallet.BlockTransactionHash;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A wallet on a web (Esplora) server is told nothing by the server, so it asks of its addresses again on a new block. A refresh asks only of
 * the addresses it has not yet asked this connection of, which after the first load is none: unless what the server said is forgotten first,
 * the refresh asks nothing and a payment received after the first load is never seen while the connection stays open. That was hidden while
 * the connection was made again on every change of tab, and is not now that a coin keeps its connection.
 * <p>
 * A server that refuses a request or fails has also said nothing of the address, which must not be taken for an address with no history.
 */
public class EsploraPollTest {
    private static final String TXID = "aa".repeat(32);

    //The app's log keeps a file open in the home folder, which Windows will not let JUnit delete
    @TempDir(cleanup = CleanupMode.NEVER)
    private static Path tempHome;

    private Network previousNetwork;
    private ServerType previousServerType;
    private Coin scope;
    private HttpServer http;

    //What the server answers for each address: a list of transactions as JSON, or a status other than 200
    private final Map<String, String> histories = new ConcurrentHashMap<>();
    private final Map<String, Integer> statuses = new ConcurrentHashMap<>();
    private final Map<String, String> retryAfter = new ConcurrentHashMap<>();
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());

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
            }

            int status = address == null ? 404 : statuses.getOrDefault(address, 200);
            if(address != null && retryAfter.containsKey(address)) {
                exchange.getResponseHeaders().add("Retry-After", retryAfter.get(address));
            }
            byte[] body = (status == 200 ? histories.getOrDefault(address, "[]") : "refused").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        http.start();

        CoinConnections.clear();
        CoinConnection connection = TestConnection.get();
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
    public void aRefreshAsksNothingOfAddressesAlreadyAskedOf() throws Exception {
        Wallet wallet = wallet();
        List<WalletNode> nodes = receiveNodes(wallet);

        subscribe(wallet, nodes);
        Assertions.assertEquals(nodes.size(), asked.size(), "each address is asked of on the first load");

        //Why a refresh alone never saw a new payment: every address is already known to this connection
        histories.put(wallet.getAddress(nodes.get(1)).toString(), history(100));
        Map<WalletNode, Set<BlockTransactionHash>> changed = subscribe(wallet, nodes);
        Assertions.assertEquals(nodes.size(), asked.size(), "nothing more is asked");
        Assertions.assertTrue(changed.isEmpty());
    }

    @Test
    public void aPollAsksOfEveryAddressAgainAndFindsTheOneThatChanged() throws Exception {
        Wallet wallet = wallet();
        List<WalletNode> nodes = receiveNodes(wallet);
        subscribe(wallet, nodes);
        asked.clear();

        //A payment arrives at the second address after the first load
        histories.put(wallet.getAddress(nodes.get(1)).toString(), history(100));
        ElectrumServer.forgetSubscribedScriptHashes(wallet);
        Map<WalletNode, Set<BlockTransactionHash>> changed = subscribe(wallet, nodes);

        Assertions.assertEquals(nodes.size(), asked.size(), "a poll asks of every address again");
        Assertions.assertEquals(Set.of(nodes.get(1)), changed.keySet(), "and only the address that changed is fetched");
    }

    @Test
    public void aPollOfAServerThatAllowsFewRequestsAsksOnlyOfTheAddressesChosen() throws Exception {
        Wallet wallet = wallet();
        List<WalletNode> nodes = receiveNodes(wallet);
        subscribe(wallet, nodes);
        asked.clear();

        //Payments arrive at two addresses. One is among those this poll asks of, the other is not
        histories.put(wallet.getAddress(nodes.get(5)).toString(), history(100));
        histories.put(wallet.getAddress(nodes.get(9)).toString(), history(100));
        ElectrumServer.forgetSubscribedScriptHashes(wallet, List.of(nodes.get(1), nodes.get(5)));
        Map<WalletNode, Set<BlockTransactionHash>> changed = subscribe(wallet, nodes);

        Assertions.assertEquals(Set.of(wallet.getAddress(nodes.get(1)).toString(), wallet.getAddress(nodes.get(5)).toString()), Set.copyOf(asked), "two requests, not twenty");
        Assertions.assertEquals(Set.of(nodes.get(5)), changed.keySet());

        //The other is found when its turn comes
        asked.clear();
        ElectrumServer.forgetSubscribedScriptHashes(wallet, List.of(nodes.get(9)));
        changed = subscribe(wallet, nodes);
        Assertions.assertEquals(List.of(wallet.getAddress(nodes.get(9)).toString()), asked);
        Assertions.assertTrue(changed.containsKey(nodes.get(9)));
    }

    @Test
    public void aPollLeavesTheAddressesOfAnotherWalletAlone() throws Exception {
        Wallet wallet = wallet();
        Wallet other = wallet(2);
        subscribe(wallet, receiveNodes(wallet));
        subscribe(other, receiveNodes(other));
        asked.clear();

        ElectrumServer.forgetSubscribedScriptHashes(wallet);
        subscribe(other, receiveNodes(other));
        Assertions.assertTrue(asked.isEmpty(), "the other wallet polls for itself");
    }

    @Test
    public void aServerThatRefusesARequestHasNotSaidTheAddressIsEmpty() throws Exception {
        Wallet wallet = wallet();
        List<WalletNode> nodes = receiveNodes(wallet);
        String refused = wallet.getAddress(nodes.get(1)).toString();
        //Limited, and for longer than is waited inside a request, so the refusal surfaces at once and the test does not wait
        statuses.put(refused, 429);
        retryAfter.put(refused, "61");
        Assertions.assertFalse(ElectrumServer.isLimitedBackend(Coin.PEPECOIN));

        Assertions.assertThrows(ServerException.class, () -> subscribe(wallet, nodes), "the load fails and is made again");
        Assertions.assertTrue(asked.contains(refused));
        //From now on a wallet polls this server of fewer addresses at a time
        Assertions.assertTrue(ElectrumServer.isLimitedBackend(Coin.PEPECOIN));

        //Nothing was taken as said of any address, the refused one among them, so the next load asks of every one of them
        for(WalletNode node : nodes) {
            Assertions.assertFalse(ElectrumServer.getSubscribedScriptHashes().containsKey(ElectrumServer.getScriptHash(node)), node.getDerivationPath());
        }
    }

    @Test
    public void anAnswerThatIsNotAHistoryIsStillAnAnswer() throws Exception {
        Wallet wallet = wallet();
        List<WalletNode> nodes = receiveNodes(wallet);
        //Some servers answer for an address they have never seen with a client error. That is their answer: the address has no history
        statuses.put(wallet.getAddress(nodes.get(2)).toString(), 404);

        Map<WalletNode, Set<BlockTransactionHash>> changed = subscribe(wallet, nodes);
        Assertions.assertTrue(changed.isEmpty());
        Assertions.assertEquals(nodes.size(), asked.size(), "the load carries on to the addresses after it");
    }

    private static Map<WalletNode, Set<BlockTransactionHash>> subscribe(Wallet wallet, List<WalletNode> nodes) throws ServerException {
        Map<WalletNode, Set<BlockTransactionHash>> nodeTransactionMap = new TreeMap<>();
        new ElectrumServer().subscribeWalletNodes(wallet, nodes, nodeTransactionMap, 0);
        return nodeTransactionMap;
    }

    private static String history(int height) {
        return "[{\"txid\":\"" + TXID + "\",\"status\":{\"confirmed\":true,\"block_height\":" + height + ",\"block_hash\":\"" + "bb".repeat(32) + "\",\"block_time\":1700000000},\"fee\":1000,\"vout\":[]}]";
    }

    private static List<WalletNode> receiveNodes(Wallet wallet) {
        return new ArrayList<>(wallet.getNode(KeyPurpose.RECEIVE).getChildren());
    }

    private static Wallet wallet() throws MnemonicException {
        return wallet(1);
    }

    private static Wallet wallet(int seedNumber) throws MnemonicException {
        Wallet wallet = new Wallet("poll" + seedNumber);
        wallet.setCoin(Coin.PEPECOIN);
        wallet.setPolicyType(PolicyType.SINGLE_HD);
        wallet.setScriptType(ScriptType.P2PKH);
        DeterministicSeed seed = new DeterministicSeed(Utils.hexToBytes(String.format("%032x", seedNumber)), "", 0);
        Keystore keystore = Keystore.fromSeed(seed, PolicyType.SINGLE_HD, ScriptType.P2PKH.getDefaultDerivation());
        keystore.setLabel("Keystore");
        wallet.getKeystores().add(keystore);
        wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, ScriptType.P2PKH, wallet.getKeystores(), null));
        wallet.getNode(KeyPurpose.RECEIVE).fillToIndex(2);
        return wallet;
    }
}
