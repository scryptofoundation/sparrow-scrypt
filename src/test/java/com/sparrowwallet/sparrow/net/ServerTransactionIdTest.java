package com.sparrowwallet.sparrow.net;

import com.github.arteam.simplejsonrpc.client.Transport;
import com.google.common.net.HostAndPort;
import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.address.Address;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.*;
import com.sparrowwallet.drongo.wallet.*;
import com.sparrowwallet.sparrow.TestCoinScope;
import com.sparrowwallet.sparrow.TestHome;
import com.sparrowwallet.sparrow.io.Config;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.function.ThrowingConsumer;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A transaction that a server gives is the one it was asked for by its content, wherever it is read. */
@ExtendWith(TestCoinScope.class)
public class ServerTransactionIdTest {
    private static final Address ADDRESS = ScriptType.P2PKH.getAddress(new byte[20]);
    private static final Transaction REAL = payment(1, 50_000L, ADDRESS);
    private static final Sha256Hash TXID = REAL.getTxId();
    private static final String REAL_HEX = Utils.bytesToHex(REAL.bitcoinSerialize());
    private static final String WRONG_HEX = Utils.bytesToHex(payment(2, 2_000L, ADDRESS).bitcoinSerialize());

    //The log in it is still open when the class ends, and Windows does not delete an open file
    @TempDir(cleanup = CleanupMode.NEVER)
    static Path tempHome;
    private static TestHome testHome;

    private final Server server = new Server();
    private ServerType previousServerType;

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
        previousServerType = Config.get().getServerType();
        Config.get().setServerType(ServerType.ELECTRUM_SERVER);
        connect();
    }

    @AfterEach
    public void tearDown() {
        disconnect();
        Config.get().setServerType(previousServerType);
    }

    /** Puts the server behind the connection of the coin this thread acts for. */
    private void connect() {
        TestConnection.get().electrumServerRpc = server;
        TestConnection.get().transport = new UnusedTransport();
        TestConnection.get().serverCapability = null;
        ElectrumServer.clearPreviousServerState();
        ElectrumServer.getSubscribedScriptHashes().clear();
    }

    private static void disconnect() {
        ElectrumServer.clearPreviousServerState();
        ElectrumServer.getSubscribedScriptHashes().clear();
        TestConnection.get().electrumServerRpc = null;
        TestConnection.get().transport = null;
    }

    private static Transaction payment(int number, long value, Address address) {
        Transaction transaction = new Transaction();
        transaction.addInput(Sha256Hash.of(new byte[] {(byte)number}), 0, new Script(new byte[0]));
        transaction.addOutput(value, address);
        return transaction;
    }

    /** Other transactions with an MWEB input, alone and beside an ordinary one. */
    private static List<String> withMwebInput(Sha256Hash txid) {
        Transaction alone = new Transaction();
        alone.addOutput(2_000L, ADDRESS);
        alone.setMwebTxId(txid);
        Transaction beside = payment(2, 2_000L, ADDRESS);
        beside.setMwebTxId(txid);
        List<String> hexes = new ArrayList<>();
        for(Transaction transaction : List.of(alone, beside)) {
            String hex = Utils.bytesToHex(transaction.bitcoinSerializeFull());
            Assertions.assertTrue(new Transaction(Utils.hexToBytes(hex)).isMweb());
            hexes.add(hex);
        }
        return hexes;
    }

    /** Tries all of them, also after one has failed. */
    private static <T> void assertForEach(List<T> cases, ThrowingConsumer<T> assertion) {
        Assertions.assertAll(cases.stream().map(each -> () -> assertion.accept(each)));
    }

    private static Transaction inWallet(Sha256Hash txid) throws ServerException {
        Map<BlockTransactionHash, Transaction> references = new HashMap<>();
        references.put(new BlockTransaction(txid, 0, null, null, null), null);
        BlockTransaction read = new ElectrumServer().getTransactions(new Wallet("test"), references, Map.of()).get(txid);
        return read == null ? null : read.getTransaction();
    }

    @Test
    public void inTheHistoryOfAWallet() throws Exception {
        server.answers.put(TXID, REAL_HEX);
        Assertions.assertEquals(50_000L, inWallet(TXID).getOutputs().getFirst().getValue());
        server.answers.put(TXID, WRONG_HEX);
        Assertions.assertThrows(ServerException.class, () -> inWallet(TXID));
        assertForEach(withMwebInput(TXID), hex -> {
            server.answers.put(TXID, hex);
            Assertions.assertThrows(ServerException.class, () -> inWallet(TXID));
        });
    }

    @Test
    public void aMinedRewardIsStillRead() throws Exception {
        Transaction reward = new Transaction();
        reward.addInput(Sha256Hash.ZERO_HASH, 0xffffffffL, new Script(new byte[] {1, 2}));
        reward.addOutput(70_000L, ADDRESS);
        server.answers.put(reward.getTxId(), Utils.bytesToHex(reward.bitcoinSerializeFull()));
        Assertions.assertEquals(70_000L, inWallet(reward.getTxId()).getOutputs().getFirst().getValue());
    }

    @Test
    public void inTheCoinsOfAnAddress() throws Exception {
        server.paid.put(TXID, ADDRESS);
        server.answers.put(TXID, REAL_HEX);
        Assertions.assertEquals(List.of(50_000L), new ElectrumServer().getUtxos(ADDRESS).stream().map(TransactionOutput::getValue).toList());
        server.answers.put(TXID, WRONG_HEX);
        Assertions.assertThrows(ServerException.class, () -> new ElectrumServer().getUtxos(ADDRESS));
        assertForEach(withMwebInput(TXID), hex -> {
            server.answers.put(TXID, hex);
            Assertions.assertThrows(ServerException.class, () -> new ElectrumServer().getUtxos(ADDRESS));
        });
    }

    @Test
    public void amongTheTransactionsThatAreSpent() throws Exception {
        Method fetch = ElectrumServer.class.getDeclaredMethod("fetchSpentTransactions", Wallet.class, Collection.class, Function.class, Map.class);
        fetch.setAccessible(true);
        Field spent = ElectrumServer.class.getDeclaredField("spentTransactionsThisPass");
        spent.setAccessible(true);

        //What another party spends beside a taproot coin of the wallet is asked of the server
        Wallet wallet = taprootWallet();
        Address address = wallet.getAddress(firstNode(wallet));
        Transaction own = payment(3, 60_000L, address);
        Transaction third = payment(4, 70_000L, ADDRESS);
        server.answers.put(third.getTxId(), Utils.bytesToHex(third.bitcoinSerialize()));
        Transaction spend = new Transaction();
        for(Transaction transaction : List.of(own, REAL, third)) {
            spend.addInput(transaction.getTxId(), 0, new Script(new byte[0]));
        }
        spend.addOutput(100_000L, ADDRESS);
        Function<Sha256Hash, Transaction> known = txid -> txid.equals(own.getTxId()) ? own : null;
        Map<Script, WalletNode> scripts = Map.of(address.getOutputScript(), firstNode(wallet));

        List<String> answers = new ArrayList<>(List.of(REAL_HEX, WRONG_HEX));
        answers.addAll(withMwebInput(TXID));
        assertForEach(answers, hex -> {
            server.answers.put(TXID, hex);
            ElectrumServer electrumServer = new ElectrumServer();
            fetch.invoke(electrumServer, wallet, List.of(spend), known, scripts);
            Set<Sha256Hash> expected = hex.equals(REAL_HEX) ? Set.of(TXID, third.getTxId()) : Set.of(third.getTxId());
            Assertions.assertEquals(expected, ((Map<?, ?>)spent.get(electrumServer)).keySet());
        });
    }

    @Test
    public void inAnAnswerWithDetails() {
        VerboseTransaction verbose = new VerboseTransaction();
        verbose.txid = TXID.toString();
        verbose.hex = REAL_HEX;
        Assertions.assertEquals(TXID, verbose.getBlockTransaction().getTransaction().getTxId());
        verbose.hex = WRONG_HEX;
        Assertions.assertThrows(IllegalStateException.class, verbose::getBlockTransaction);
        assertForEach(withMwebInput(TXID), hex -> {
            verbose.hex = hex;
            Assertions.assertThrows(IllegalStateException.class, verbose::getBlockTransaction);
        });
    }

    @Test
    public void inAnAnswerWithoutDetails() {
        Assertions.assertEquals(TXID.toString(), withoutDetails(REAL_HEX).get(TXID.toString()).txid);
        //A wrong one is given on under its own id, which is what the caller compares
        Assertions.assertNotEquals(TXID.toString(), withoutDetails(WRONG_HEX).get(TXID.toString()).txid);
        assertForEach(withMwebInput(TXID), hex -> Assertions.assertEquals(Set.of(), withoutDetails(hex).keySet()));
    }

    private static Map<String, VerboseTransaction> withoutDetails(String hex) {
        Transport transport = request -> {
            Matcher id = Pattern.compile("\"id\"\\s*:\\s*(\\d+)").matcher(request);
            Assertions.assertTrue(id.find(), request);
            return "{\"jsonrpc\":\"2.0\",\"id\":" + id.group(1) + (request.contains("true") ? ",\"error\":{\"code\":1,\"message\":\"verbose transactions are not supported\"}}" : ",\"result\":\"" + hex + "\"}");
        };
        return new SimpleElectrumServerRpc().getVerboseTransactions(transport, Set.of(TXID.toString()), null);
    }

    private static WalletNode firstNode(Wallet wallet) {
        return wallet.getNode(KeyPurpose.RECEIVE).getChildren().iterator().next();
    }

    private static Wallet taprootWallet() throws MnemonicException {
        Wallet wallet = new Wallet("test");
        wallet.setCoin(Coin.get());
        wallet.setPolicyType(PolicyType.SINGLE_HD);
        wallet.setScriptType(ScriptType.P2TR);
        DeterministicSeed seed = new DeterministicSeed(Utils.hexToBytes(String.format("%032x", 1)), "", 0);
        wallet.getKeystores().add(Keystore.fromSeed(seed, PolicyType.SINGLE_HD, ScriptType.P2TR.getDefaultDerivation()));
        wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, ScriptType.P2TR, wallet.getKeystores(), null));
        wallet.getNode(KeyPurpose.RECEIVE).fillToIndex(0);
        return wallet;
    }

    /** Gives the bytes it was told for each id, and names each paid transaction, unconfirmed, in the history of its address. */
    private static class Server extends SimpleElectrumServerRpc {
        private final Map<Sha256Hash, String> answers = new HashMap<>();
        private final Map<Sha256Hash, Address> paid = new HashMap<>();

        private ScriptHashTx[] history(String scriptHash) {
            return paid.entrySet().stream().filter(entry -> ElectrumServer.getScriptHash(entry.getValue()).equals(scriptHash))
                    .map(entry -> new ScriptHashTx(0, entry.getKey().toString(), 1_000L)).toArray(ScriptHashTx[]::new);
        }

        @Override
        public Map<String, String> subscribeScriptHashes(Transport transport, Wallet wallet, Map<String, String> pathScriptHashes) {
            Map<String, String> result = new LinkedHashMap<>();
            pathScriptHashes.forEach((path, scriptHash) -> result.put(path, ElectrumServer.getScriptHashStatus(List.of(history(scriptHash)))));
            return result;
        }

        @Override
        public Map<String, ScriptHashTx[]> getScriptHashHistory(Transport transport, Wallet wallet, Map<String, String> pathScriptHashes, boolean failOnError) {
            Map<String, ScriptHashTx[]> result = new LinkedHashMap<>();
            pathScriptHashes.forEach((path, scriptHash) -> result.put(path, history(scriptHash)));
            return result;
        }

        @Override
        public Map<String, String> getTransactions(Transport transport, Wallet wallet, Set<String> txids) {
            Map<String, String> result = new LinkedHashMap<>();
            txids.forEach(txid -> result.put(txid, answers.get(Sha256Hash.wrap(txid))));
            return result;
        }
    }

    private static class UnusedTransport extends TcpTransport {
        UnusedTransport() {
            super(HostAndPort.fromParts("localhost", 1));
        }

        @Override
        public String pass(String request) {
            throw new UnsupportedOperationException("The fake server answers without the transport");
        }

        @Override
        public boolean isConnected() {
            return true;
        }
    }
}
