package com.sparrowwallet.sparrow.io;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyDerivation;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.crypto.Argon2KeyDeriver;
import com.sparrowwallet.drongo.crypto.ECKey;
import com.sparrowwallet.drongo.crypto.EncryptionType;
import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.StandardAccount;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.TestHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Wallet files from before a wallet had a coin of its own. Such a wallet is of one coin, whatever the tab in front is of when it is opened and after that.
 * Throwaway wallets without coins, no network.
 */
public class WalletWithoutStoredCoinTest {
    private static final String LEGACY = "m/44'/2'/0'";
    private static final String NESTED_SEGWIT = "m/49'/2'/0'";
    private static final String NATIVE_SEGWIT = "m/84'/2'/0'";

    @TempDir
    private Path home;
    @TempDir
    private Path files;
    private TestHome testHome;
    private Coin previousGlobal;
    private Coin previousScope;
    private int made;
    private final List<Storage> storages = new ArrayList<>();

    @BeforeEach
    void setUp() {
        testHome = TestHome.use(home);
        previousGlobal = Coin.getGlobal();
        previousScope = Coin.beginScope(null);
    }

    @AfterEach
    void tearDown() {
        storages.forEach(Storage::closeAndWait);
        Coin.set(previousGlobal);
        Coin.endScope(previousScope);
        testHome.restore();
    }

    /** A closed file, and the first receive addresses of its wallet and its account when it was made. The oldest files have no account in them. */
    private record Old(File file, String password, String address, String accountAddress) {}

    private Storage storage(PersistenceType type, File file) {
        Storage storage = new Storage(type, file);
        storages.add(storage);
        return storage;
    }

    private Old old(PersistenceType type, String folder, ScriptType scriptType, String path, Coin stored, String password) throws Exception {
        Path parent = Files.createDirectories(files.resolve("place-" + made++).resolve(folder));
        Coin previousCoin = Coin.beginScope(stored == null ? Coin.LITECOIN : stored);
        try {
            Wallet master = new Wallet("old");
            master.setPolicyType(PolicyType.SINGLE_HD);
            master.setScriptType(scriptType);
            Keystore keystore = Keystore.fromSeed(new DeterministicSeed(Utils.hexToBytes(String.format("%032x", 7)), "", 0), PolicyType.SINGLE_HD, KeyDerivation.parsePath(path));
            keystore.setLabel("Keystore 1");
            master.getKeystores().add(keystore);
            master.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, scriptType, master.getKeystores(), 1));
            master.setCoin(stored);
            boolean withAccount = type == PersistenceType.DB;
            if(withAccount) {
                master.addChildWallet(StandardAccount.ACCOUNT_1);
            }
            String address = master.getFreshNode(KeyPurpose.RECEIVE).getAddress().toString();
            String accountAddress = withAccount ? master.getChildWallets().getFirst().getFreshNode(KeyPurpose.RECEIVE).getAddress().toString() : null;

            Storage storage = storage(type, parent.resolve("old." + type.getExtension()).toFile());
            storage.setKeyDeriver(new Argon2KeyDeriver());
            if(password == null) {
                storage.setEncryptionPubKey(Storage.NO_PASSWORD_KEY);
            } else {
                ECKey fullKey = storage.getEncryptionKey(password);
                Key key = new Key(fullKey.getPrivKeyBytes(), storage.getKeyDeriver().getSalt(), EncryptionType.Deriver.ARGON2);
                for(Wallet wallet : master.getAllWallets()) {
                    wallet.encrypt(key);
                }
                storage.setEncryptionPubKey(ECKey.fromPublicOnly(fullKey));
            }
            if(!withAccount && keystore.getMwebScanPrivateKey() != null) {
                //That format has no keys of the kind that are derived
                keystore.setMwebScanPrivateKey(ECKey.fromPrivate(keystore.getMwebScanPrivateKey().getPrivKeyBytes()));
                keystore.setMwebSpendPublicKey(ECKey.fromPublicOnly(keystore.getMwebSpendPublicKey().getPubKey()));
            }
            for(Wallet wallet : master.getAllWallets()) {
                storage.saveWallet(wallet);
            }
            storages.remove(storage);       //a wallet file is closed only once
            storage.closeAndWait();
            return new Old(storage.getWalletFile(), password, address, accountAddress);
        } finally {
            Coin.endScope(previousCoin);
        }
    }

    /** As the window opens it. */
    private Wallet open(PersistenceType type, Old old) throws Exception {
        Storage storage = storage(type, old.file());
        WalletAndKey walletAndKey = old.password() == null ? storage.loadUnencryptedWallet() : storage.loadEncryptedWallet(old.password());
        Wallet master = walletAndKey.getWallet();
        storage.restorePublicKeysFromSeed(master, walletAndKey.getKey());
        for(Wallet account : master.getChildWallets()) {
            storage.restorePublicKeysFromSeed(account, walletAndKey.getKey());
        }
        return master;
    }

    /** The window writes an address while the coin of the wallet's tab is the active one, which is the coin that the wallet names. */
    private static String getFirstAddress(Wallet wallet) {
        Coin previousCoin = Coin.beginScope(wallet.getCoin());
        try {
            return wallet.getNode(KeyPurpose.RECEIVE).getChildren().iterator().next().getAddress().toString();
        } finally {
            Coin.endScope(previousCoin);
        }
    }

    private static void assertIsLitecoin(Old old, Wallet master, String when) {
        Assertions.assertTrue(master.isValid(), when);
        Assertions.assertEquals(old.address(), getFirstAddress(master), when);
        Assertions.assertEquals(Coin.LITECOIN, master.getCoin(), when);
        Assertions.assertEquals(old.accountAddress() == null ? 0 : 1, master.getChildWallets().size(), when);
        for(Wallet account : master.getChildWallets()) {
            Assertions.assertEquals(old.accountAddress(), getFirstAddress(account), when);
            Assertions.assertEquals(Coin.LITECOIN, account.getCoin(), when);
        }
    }

    /** Opens it with a tab of Dogecoin in front, and then goes to tabs of other coins. */
    private void assertStaysLitecoin(PersistenceType type, Old old) throws Exception {
        Coin.set(Coin.DOGECOIN);
        Wallet master = open(type, old);
        assertIsLitecoin(old, master, "opened with Dogecoin in front");
        for(Coin front : List.of(Coin.PEPECOIN, Coin.LITECOIN, Coin.DOGECOIN)) {
            Coin.set(front);
            assertIsLitecoin(old, master, "after a change to " + front);
        }

        Coin previousCoin = Coin.beginScope(Coin.DOGECOIN);
        try {
            assertIsLitecoin(old, master, "on a thread that works for Dogecoin");
        } finally {
            Coin.endScope(previousCoin);
        }
    }

    private static void assertNoCoinIsStored(Old old) throws Exception {
        Class.forName("org.h2.Driver");
        String path = old.file().getAbsolutePath();
        String url = "jdbc:h2:" + path.substring(0, path.length() - PersistenceType.DB.getExtension().length() - 1) + ";DATABASE_TO_UPPER=false;DB_CLOSE_ON_EXIT=FALSE";
        for(String schema : List.of("wallet_master", "wallet_" + StandardAccount.ACCOUNT_1.getName())) {
            try(Connection connection = DriverManager.getConnection(url, "sa", ""); Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery("select coin from \"" + schema + "\".wallet")) {
                Assertions.assertTrue(resultSet.next());
                Assertions.assertNull(resultSet.getString(1), "the made file names a coin in " + schema);
            }
        }
    }

    @Test
    public void walletStaysLitecoinWhateverIsInFront() throws Exception {
        for(String password : Arrays.asList(null, "one")) {
            Old old = old(PersistenceType.DB, "wallets", ScriptType.P2WPKH, NATIVE_SEGWIT, null, password);
            if(password == null) {
                assertNoCoinIsStored(old);
            }
            assertStaysLitecoin(PersistenceType.DB, old);
        }
    }

    /** With the number of Dogecoin the same script is a valid address there. That chain has no SegWit, so nothing would protect what is sent to it. */
    @Test
    public void nestedSegwitAddressIsNotOneOfDogecoin() throws Exception {
        Old old = old(PersistenceType.DB, "wallets", ScriptType.P2SH_P2WPKH, NESTED_SEGWIT, null, null);
        Assertions.assertTrue(old.address().startsWith("M"), old.address());
        assertStaysLitecoin(PersistenceType.DB, old);
    }

    @Test
    public void legacyAddressIsNotOneOfDogecoin() throws Exception {
        Old old = old(PersistenceType.DB, "wallets", ScriptType.P2PKH, LEGACY, null, null);
        Assertions.assertTrue(old.address().startsWith("L"), old.address());
        assertStaysLitecoin(PersistenceType.DB, old);
    }

    @Test
    public void walletThatIsOpenedForAnotherCoinIsLitecoin() throws Exception {
        Old old = old(PersistenceType.DB, "wallets", ScriptType.P2WPKH, NATIVE_SEGWIT, null, null);
        Coin previousCoin = Coin.beginScope(Coin.DOGECOIN);
        try {
            assertIsLitecoin(old, open(PersistenceType.DB, old), "opened on a thread that works for Dogecoin");
        } finally {
            Coin.endScope(previousCoin);
        }
    }

    /** The oldest files are saved as a database when they are opened. */
    @Test
    public void oldestFileStaysLitecoin() throws Exception {
        Old old = old(PersistenceType.JSON, "wallets", ScriptType.P2WPKH, NATIVE_SEGWIT, null, null);
        assertStaysLitecoin(PersistenceType.JSON, old);
    }

    /** As before: the folder speaks first, then the path of the keys. */
    @Test
    public void folderAndPathSpeakBeforeThat() throws Exception {
        Coin.set(Coin.LITECOIN);
        for(Map.Entry<String, Coin> folder : Map.of("doge", Coin.DOGECOIN, "Sparrow-PEP", Coin.PEPECOIN, "ltc", Coin.LITECOIN).entrySet()) {
            Wallet master = open(PersistenceType.DB, old(PersistenceType.DB, folder.getKey(), ScriptType.P2PKH, LEGACY, null, null));
            Assertions.assertEquals(folder.getValue(), master.getCoin(), folder.getKey());
            Assertions.assertEquals(folder.getValue(), master.getChildWallets().getFirst().getCoin(), folder.getKey());
        }
        for(Map.Entry<String, Coin> path : Map.of("m/44'/3'/0'", Coin.DOGECOIN, "m/44'/3434'/0'", Coin.PEPECOIN, "m/44'/762'/0'", Coin.BELLSCOIN).entrySet()) {
            Wallet master = open(PersistenceType.DB, old(PersistenceType.DB, "wallets", ScriptType.P2PKH, path.getKey(), null, null));
            Assertions.assertEquals(path.getValue(), master.getCoin(), path.getKey());
            Assertions.assertEquals(path.getValue(), master.getChildWallets().getFirst().getCoin(), path.getKey());
        }
    }

    @Test
    public void coinInTheFileStays() throws Exception {
        Coin.set(Coin.LITECOIN);
        Old old = old(PersistenceType.DB, "wallets", ScriptType.P2PKH, LEGACY, Coin.DOGECOIN, null);
        Wallet master = open(PersistenceType.DB, old);
        Assertions.assertEquals(Coin.DOGECOIN, master.getCoin());
        Assertions.assertEquals(Coin.DOGECOIN, master.getChildWallets().getFirst().getCoin());
        Assertions.assertEquals(old.address(), getFirstAddress(master));
        Assertions.assertTrue(old.address().startsWith("D"), old.address());
    }
}
