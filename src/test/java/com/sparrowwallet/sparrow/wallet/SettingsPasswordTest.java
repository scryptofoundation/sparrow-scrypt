package com.sparrowwallet.sparrow.wallet;

import com.google.common.eventbus.Subscribe;
import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.crypto.ECKey;
import com.sparrowwallet.drongo.crypto.EncryptedData;
import com.sparrowwallet.drongo.crypto.EncryptionType;
import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.crypto.KeyCrypterException;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.KeystoreSource;
import com.sparrowwallet.drongo.wallet.LitVmLink;
import com.sparrowwallet.drongo.wallet.MasterPrivateExtendedKey;
import com.sparrowwallet.drongo.wallet.MnemonicException;
import com.sparrowwallet.drongo.wallet.StandardAccount;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.EventManager;
import com.sparrowwallet.sparrow.TestHome;
import com.sparrowwallet.sparrow.event.WalletFilePasswordChangedEvent;
import com.sparrowwallet.sparrow.event.WalletLabelChangedEvent;
import com.sparrowwallet.sparrow.io.KeysCheck;
import com.sparrowwallet.sparrow.io.KeysLockedException;
import com.sparrowwallet.sparrow.io.LitVmLinks;
import com.sparrowwallet.sparrow.io.PersistenceType;
import com.sparrowwallet.sparrow.io.Storage;
import com.sparrowwallet.sparrow.io.StorageException;
import com.sparrowwallet.sparrow.io.WalletAndKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The settings pages of a wallet file's accounts are open side by side. Whatever is applied in them and in which order, the file and every
 * secret in it open with the wallet's present password. Throwaway wallets without coins, no network.
 */
public class SettingsPasswordTest {
    @TempDir
    private static Path tempHome;
    private static TestHome testHome;

    private static final String PASSPHRASE = "throwaway";
    private static final String LITVM_KEY = String.format("%064x", 7);
    private static final Consumer<SettingsWalletForm> GAP_LIMIT = form -> form.gapLimitChanged(form.getWallet().getGapLimit() + 5);
    private static final Consumer<SettingsWalletForm> LABEL = form -> form.getWallet().getKeystores().getFirst().setLabel("Renamed");

    @BeforeAll
    public static void setUpAll() {
        testHome = TestHome.use(tempHome);
    }

    @AfterAll
    public static void tearDownAll() {
        testHome.restore();
    }

    private final List<SettingsWalletForm> openForms = new ArrayList<>();
    private boolean pagesAreTold = true;

    @BeforeEach
    public void setUp() {
        EventManager.get().register(this);
    }

    @AfterEach
    public void tearDown() {
        EventManager.get().unregister(this);
    }

    /** What every open settings page does, see SettingsController.walletFilePasswordChanged. */
    @Subscribe
    public void walletFilePasswordChanged(WalletFilePasswordChangedEvent event) {
        if(pagesAreTold) {
            openForms.stream().filter(event::concerns).forEach(SettingsWalletForm::filePasswordChanged);
        }
    }

    private static Keystore seedKeystore(String passphrase) {
        return seedKeystore(3, passphrase);
    }

    private static Keystore seedKeystore(int entropy, String passphrase) {
        try {
            DeterministicSeed seed = new DeterministicSeed(Utils.hexToBytes(String.format("%032x", entropy)), passphrase, 0);
            return Keystore.fromSeed(seed, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation());
        } catch(MnemonicException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String secretOf(Keystore keystore) {
        return keystore.hasSeed() ? String.join(" ", keystore.getSeed().getMnemonicCode()) : Utils.bytesToHex(keystore.getMasterPrivateExtendedKey().getSecretBytes());
    }

    /** An open wallet file: a master wallet, the accounts added to it, and the password it stands under (null: none). */
    private class OpenWallet {
        private boolean savingFails;
        private boolean savingFailsHalfway;
        private boolean deleteBackups;
        private Wallet failingUpdate;       //the writes of this wallet fail, which the app only logs
        private final Storage storage = new Storage(PersistenceType.DB, new File(tempHome.toFile(), "password-" + System.nanoTime() + ".mv.db")) {
            private boolean closed;

            /** A storage can be closed only once, and what reads the file closes it first. */
            @Override
            public void closeAndWait() {
                if(!closed) {
                    closed = true;
                    super.closeAndWait();
                }
            }

            @Override
            public void saveWallet(Wallet wallet) throws IOException, StorageException {
                if(savingFails) {
                    throw new IOException("disk full");
                }
                if(savingFailsHalfway) {
                    //The wallet's tables are emptied first, and filling them again fails at the first of them
                    Policy policy = wallet.getDefaultPolicy();
                    wallet.setDefaultPolicy(null);
                    try {
                        super.saveWallet(wallet);
                    } finally {
                        wallet.setDefaultPolicy(policy);
                    }
                    return;
                }
                super.saveWallet(wallet);
            }

            @Override
            public void updateWallet(Wallet wallet) throws IOException, StorageException {
                if(wallet != failingUpdate) {
                    super.updateWallet(wallet);
                }
            }
        };
        private final Wallet masterWallet = new Wallet("password");
        private final String secret;
        private final Map<String, String> ownSecrets = new HashMap<>();     //of the accounts whose seed is not the one of the master wallet, by name
        private final List<String> staleLinks = new ArrayList<>();     //the accounts holding a copy of the LitVM link that is locked with an earlier password
        private final List<Wallet> applied = new ArrayList<>();     //the open wallets whose gap limit and label are to be in the file
        private String password;

        OpenWallet(String password, List<Function<Wallet, Wallet>> accounts) throws Exception {
            this(seedKeystore(""), password, accounts);
        }

        OpenWallet(Keystore keystore, String password, List<Function<Wallet, Wallet>> accounts) throws Exception {
            this(PolicyType.SINGLE_HD, ScriptType.P2WPKH, List.of(keystore), password, accounts);
        }

        /** The first of the keystores is the one with the key that is read back. */
        OpenWallet(PolicyType policyType, ScriptType scriptType, List<Keystore> keystores, String password, List<Function<Wallet, Wallet>> accounts) throws Exception {
            masterWallet.setCoin(Coin.LITECOIN);
            masterWallet.setPolicyType(policyType);
            masterWallet.setScriptType(scriptType);
            secret = secretOf(keystores.getFirst());
            masterWallet.getKeystores().addAll(keystores);
            masterWallet.setDefaultPolicy(Policy.getPolicy(policyType, scriptType, masterWallet.getKeystores(), 1));
            for(Function<Wallet, Wallet> account : accounts) {
                account.apply(masterWallet);
            }
            masterWallet.setLitVmLink(LitVmLink.fromPrivateKey(LITVM_KEY));

            this.password = password;
            storage.setEncryptionPubKey(encrypt(masterWallet, password));
            storage.saveWallet(masterWallet);
            for(Wallet childWallet : masterWallet.getChildWallets()) {
                storage.saveWallet(childWallet);
            }
        }

        /** The settings page of the account at the index: 0 is the master wallet. */
        SettingsWalletForm settings(int index) {
            Wallet wallet = index == 0 ? masterWallet : masterWallet.getChildWallets().get(index - 1);
            SettingsWalletForm form = new SettingsWalletForm(storage, wallet, null);
            openForms.add(form);
            return form;
        }

        /** Opens the same wallet file a second time and keeps the connection, as opening the wallet twice does. The caller closes what is returned. */
        Storage holdFileOpenAgain() throws Exception {
            Storage second = new Storage(PersistenceType.DB, storage.getWalletFile());
            try {
                if(password == null) {
                    second.loadUnencryptedWallet();
                } else {
                    second.loadEncryptedWallet(password);
                }
            } catch(IOException e) {
                if(System.getProperty("os.name", "").toLowerCase().contains("win")
                        && e.getMessage() != null
                        && e.getMessage().contains("another process has locked a portion of the file")) {
                    second.closeAndWait();
                    storage.closeAndWait();
                    Assumptions.abort("This platform does not hold the same encrypted wallet file open twice");
                }
                throw e;
            }
            return second;
        }

        private Key key(ECKey fullKey) {
            return new Key(fullKey.getPrivKeyBytes(), storage.getKeyDeriver().getSalt(), EncryptionType.Deriver.ARGON2);
        }

        /** Encrypts the keys which are not encrypted, and returns the key the file is then to have. */
        private ECKey encrypt(Wallet master, String newPassword) throws Exception {
            if(newPassword == null) {
                return Storage.NO_PASSWORD_KEY;
            }

            ECKey fullKey = storage.getEncryptionKey(newPassword);
            Key key = key(fullKey);
            master.encrypt(key);
            master.getChildWallets().forEach(childWallet -> childWallet.encrypt(key));
            return ECKey.fromPublicOnly(fullKey);
        }

        /** Adds an account to the open wallet, with its keys encrypted as the others, without telling the open pages. It may be left unsaved, as one still to be completed is. */
        Wallet addAccount(Function<Wallet, Wallet> account, boolean save) throws Exception {
            if(password != null) {
                Assertions.assertTrue(SameSeedChildWallets.unlock(masterWallet, key(storage.getEncryptionKey(password))));
            }
            Wallet childWallet = SameSeedChildWallets.addWithoutLink(masterWallet, account);
            encrypt(masterWallet, password);
            if(save) {
                storage.saveWallet(childWallet);
            }
            return childWallet;
        }

        /** Gives the account a copy of the LitVM link as earlier versions did, locked with the password. */
        LitVmLink addOldLink(int index, String linkPassword) throws Exception {
            Wallet childWallet = masterWallet.getChildWallets().get(index - 1);
            LitVmLink link = LitVmLink.fromPrivateKey(LITVM_KEY);
            childWallet.setLitVmLink(linkPassword == null ? link : link.encrypt(key(storage.getEncryptionKey(linkPassword))));
            storage.saveWallet(childWallet);
            if(!Objects.equals(linkPassword, password)) {
                staleLinks.add(childWallet.getName());
            }
            return childWallet.getLitVmLink();
        }

        /** Locks the keys of the account in the file with another password than the one the file has. */
        void lockAccount(int index, String otherPassword) throws Exception {
            Wallet childWallet = masterWallet.getChildWallets().get(index - 1);
            childWallet.decrypt(key(storage.getEncryptionKey(password)));
            childWallet.encrypt(key(storage.getEncryptionKey(otherPassword)));
            storage.saveWallet(childWallet);
        }

        /**
         * Locks the wallet's seed with another key, so that the one of the file seems to open it, and stores an address made from what comes out then.
         *
         * @return what is stored of the address
         */
        String lockSoThatPasswordSeemsToFit(Wallet wallet) throws Exception {
            Key fileKey = key(storage.getEncryptionKey(password));
            wallet.decrypt(fileKey);
            Keystore keystore = wallet.getKeystores().getFirst();
            Keystore locked;
            int i = 1;
            do {
                locked = keystore.copy();
                locked.encrypt(new Key(Utils.hexToBytes(String.format("%064x", i++)), fileKey.getSalt(), EncryptionType.Deriver.ARGON2));
            } while(!seemsToOpen(locked, fileKey));

            Keystore rubbish = locked.copy();
            rubbish.decrypt(fileKey);
            rubbish.getSeed().setPassphrase("");
            locked.setExtendedPublicKey(Keystore.fromSeed(rubbish.getSeed(), PolicyType.SINGLE_HD, keystore.getKeyDerivation().getDerivation()).getExtendedPublicKey());
            Assertions.assertNotEquals(keystore.getExtendedPublicKey(), locked.getExtendedPublicKey());
            wallet.getKeystores().set(0, locked);
            String address = Utils.bytesToHex(wallet.getFreshNode(KeyPurpose.RECEIVE).getAddress().getData());
            storage.saveWallet(wallet);
            return address;
        }

        /** Closes the file, and returns everything stored in it for the account, or for all with null. */
        List<String> rows(String account) throws Exception {
            storage.closeAndWait();
            String filePassword = password == null ? null : Utils.bytesToHex(ECKey.fromPublicOnly(storage.getEncryptionKey(password)).getPubKey());
            String database = storage.getWalletFile().getAbsolutePath().replace(".mv.db", "");
            Class.forName("org.h2.Driver");
            List<String> rows = new ArrayList<>();
            try(Connection connection = DriverManager.getConnection("jdbc:h2:" + database + ";DATABASE_TO_UPPER=false" + (filePassword == null ? "" : ";CIPHER=AES"), "sa",
                    filePassword == null ? "" : filePassword + " ");
                Statement statement = connection.createStatement(); ResultSet resultSet = statement.executeQuery("SCRIPT NOSETTINGS")) {
                while(resultSet.next()) {
                    String row = resultSet.getString(1);
                    if(row.startsWith("INSERT INTO") && (account == null || row.startsWith("INSERT INTO \"wallet_" + account + "\"."))) {
                        rows.add(row);
                    }
                }
            }
            Assertions.assertFalse(rows.isEmpty(), "nothing is stored for " + account);
            return rows;
        }

        /** Applies a password change in the form, as the settings page does. */
        void changePassword(SettingsWalletForm form, String newPassword) throws Exception {
            if(password != null) {
                form.unlockCopy(key(storage.getEncryptionKey(password)));
            }
            password = newPassword;
            save(form);
        }

        /** Applies a change in the form with the present password. The page was told of every password change, so it is to be saved. */
        void apply(SettingsWalletForm form, Consumer<SettingsWalletForm> change) throws Exception {
            change.accept(form);
            save(form);
            Wallet live = getLive(form);
            Assertions.assertEquals(form.getWallet().getGapLimit(), live.getGapLimit());
            Assertions.assertEquals(form.getWallet().getKeystores().getFirst().getLabel(), live.getKeystores().getFirst().getLabel());
            applied.add(live);
        }

        private Wallet getLive(SettingsWalletForm form) {
            Wallet liveMaster = form.getMasterWallet();
            return form.getWallet().isMasterWallet() ? liveMaster : liveMaster.getChildWallet(form.getWallet().getName());
        }

        private void save(SettingsWalletForm form) throws Exception {
            ECKey encryptionPubKey = Storage.NO_PASSWORD_KEY;
            if(password != null) {
                ECKey fullKey = storage.getEncryptionKey(password);
                encryptionPubKey = ECKey.fromPublicOnly(fullKey);
                form.lockCopy(key(fullKey), encryptionPubKey);
            }
            form.setEncryptionPubKey(encryptionPubKey, deleteBackups);
            form.saveAndRefresh();

            //The open wallets write what was posted for them
            Wallet liveMaster = form.getMasterWallet();
            storage.updateWallet(liveMaster);
            for(Wallet childWallet : liveMaster.getChildWallets()) {
                storage.updateWallet(childWallet);
            }
            awaitWritten(liveMaster);

            //Every open settings page takes over a changed LitVM link, see SettingsController.walletLitVmChanged
            tellLinksChanged(liveMaster);
        }

        /** The label of this event is read on the thread that writes the file, after everything queued before it. */
        private void awaitWritten(Wallet liveMaster) throws InterruptedException {
            CountDownLatch written = new CountDownLatch(1);
            EventManager.get().post(new WalletLabelChangedEvent(liveMaster) {
                @Override
                public String getLabel() {
                    written.countDown();
                    return null;
                }
            });
            Assertions.assertTrue(written.await(1, TimeUnit.MINUTES), "the wallet file was not written in time");
        }

        private void tellLinksChanged(Wallet liveMaster) {
            for(SettingsWalletForm openForm : openForms) {
                openForm.litVmLinkChanged(liveMaster);
                liveMaster.getChildWallets().forEach(openForm::litVmLinkChanged);
            }
        }

        /** Closes the file, opens it with the present password as the app does, and reads every secret with it. */
        void assertOpensWithPresentPassword(int accounts) throws Exception {
            storage.closeAndWait();
            Storage reopened = new Storage(PersistenceType.DB, storage.getWalletFile());
            try {
                WalletAndKey walletAndKey = password == null ? reopened.loadUnencryptedWallet() : reopened.loadEncryptedWallet(password);
                List<Wallet> wallets = new ArrayList<>(List.of(walletAndKey.getWallet()));
                wallets.addAll(walletAndKey.getWallet().getChildWallets());
                Assertions.assertEquals(accounts, wallets.size());

                List<String> wrong = new ArrayList<>();
                for(Keystore keystore : walletAndKey.getWallet().getKeystores()) {
                    if(keystore.hasSeed() && keystore.getSeed().needsPassphrase()) {
                        //The app would ask for it here
                        keystore.getSeed().setPassphrase(PASSPHRASE);
                    }
                }
                for(Wallet wallet : wallets) {
                    try {
                        reopened.restorePublicKeysFromSeed(wallet, walletAndKey.getKey());
                    } catch(KeysLockedException e) {
                        wrong.add(wallet.getName() + " is not opened");
                    }
                    Assertions.assertTrue(wallet.getKeystores().stream().allMatch(keystore -> keystore.getExtendedPublicKey() != null), wallet.getName());
                    Keystore keystore = wallet.getKeystores().getFirst();
                    if(!opens(keystore.isEncrypted(), () -> {
                        if(keystore.isEncrypted()) {
                            keystore.decrypt(walletAndKey.getKey());
                        }
                        return ownSecrets.getOrDefault(wallet.getName(), secret).equals(secretOf(keystore));
                    })) {
                        wrong.add(wallet.getName());
                    }
                }
                for(Wallet wallet : LitVmLinks.getLinkedWallets(walletAndKey.getWallet())) {
                    LitVmLink link = wallet.getLitVmLink();
                    boolean opened = opens(link.isEncrypted() || !link.isSeparateAccount(), () -> !link.isSeparateAccount()
                            || LITVM_KEY.equals(Utils.bytesToHex((link.isEncrypted() ? link.decrypt(walletAndKey.getKey()) : link).getSecretBytes())));
                    if(opened == staleLinks.contains(wallet.getName())) {
                        wrong.add("LitVM in " + wallet.getName());
                    }
                }
                Assertions.assertEquals(List.of(), wrong, "these do not open with the wallet's password");
                for(Wallet live : applied) {
                    Wallet saved = live.isMasterWallet() ? walletAndKey.getWallet() : walletAndKey.getWallet().getChildWallet(live.getName());
                    Assertions.assertEquals(live.getGapLimit(), saved.getGapLimit());
                    Assertions.assertEquals(live.getKeystores().getFirst().getLabel(), saved.getKeystores().getFirst().getLabel());
                }
            } finally {
                reopened.closeAndWait();
            }
        }

        /** Changes the link of the open master wallet, and saves it. */
        void setLink(LitVmLink link) throws Exception {
            masterWallet.setLitVmLink(link);
            storage.saveWallet(masterWallet);
        }

        /** Closes the file, and returns what is stored in it of LitVM links. */
        List<String> linkRows() throws Exception {
            return rows(null).stream().filter(row -> row.contains("\"litVmLink\"")).toList();
        }

        /** Copies the file as it is into the folder its backups are looked for in. */
        File backup() throws IOException {
            File walletFile = storage.getWalletFile();
            File backupDir = new File(walletFile.getParentFile(), Storage.WALLETS_BACKUP_DIR);
            Files.createDirectories(backupDir.toPath());
            File backup = new File(backupDir, walletFile.getName().replace(".mv.db", "-20260101000000.mv.db"));
            try(OutputStream outputStream = new FileOutputStream(backup)) {
                storage.copyWallet(outputStream);
            }
            Assertions.assertTrue(storage.hasBackups());
            return backup;
        }

        /** Closes the file, and returns which of the passwords opens it, and then the seed of each wallet in it: "name: password", or null for none. */
        List<String> passwordsThatOpen(List<String> passwords) throws Exception {
            storage.closeAndWait();
            List<String> opened = new ArrayList<>();
            for(String filePassword : passwords) {
                Storage reopened = new Storage(PersistenceType.DB, storage.getWalletFile());
                try {
                    Wallet master = reopened.loadEncryptedWallet(filePassword).getWallet();
                    opened.add("file: " + filePassword);
                    List<Wallet> wallets = new ArrayList<>(List.of(master));
                    wallets.addAll(master.getChildWallets());
                    for(Wallet wallet : wallets) {
                        Keystore keystore = wallet.getKeystores().getFirst();
                        opened.add(wallet.getName() + ": " + passwords.stream().filter(candidate -> opens(true, () -> {
                            Keystore copy = keystore.copy();
                            copy.decrypt(candidate);
                            return secret.equals(secretOf(copy));
                        })).findFirst().orElse(null));
                    }
                    break;
                } catch(Exception e) {
                    //not this one
                } finally {
                    reopened.closeAndWait();
                }
            }
            return opened;
        }

        private boolean opens(boolean encrypted, BooleanSupplier matches) {
            try {
                return encrypted == (password != null) && matches.getAsBoolean();
            } catch(RuntimeException e) {
                return false;
            }
        }
    }

    private static final Function<Wallet, Wallet> ACCOUNT_1 = masterWallet -> masterWallet.addChildWallet(StandardAccount.ACCOUNT_1);
    private static final Function<Wallet, Wallet> ACCOUNT_2 = masterWallet -> masterWallet.addChildWallet(StandardAccount.ACCOUNT_2);

    /** What the other tests stand on: without a second change everything opens with the new password. */
    @Test
    public void passwordChangeReachesEveryAccount() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1, ACCOUNT_2));
        wallet.changePassword(wallet.settings(1), "two");
        wallet.assertOpensWithPresentPassword(3);
    }

    @Test
    public void oneAccountOnly() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        SettingsWalletForm form = wallet.settings(0);
        wallet.changePassword(form, "two");
        wallet.apply(form, GAP_LIMIT);
        wallet.assertOpensWithPresentPassword(1);
    }

    @Test
    public void gapLimitInAnotherAccount() throws Exception {
        changeInAnotherPage("one", "two", 0, 1, GAP_LIMIT, List.of(ACCOUNT_1));
    }

    @Test
    public void labelInAnotherAccount() throws Exception {
        changeInAnotherPage("one", "two", 0, 1, LABEL, List.of(ACCOUNT_1));
    }

    @Test
    public void gapLimitInTheMasterWallet() throws Exception {
        changeInAnotherPage("one", "two", 1, 0, GAP_LIMIT, List.of(ACCOUNT_1));
    }

    @Test
    public void threeAccounts() throws Exception {
        changeInAnotherPage("one", "two", 1, 2, GAP_LIMIT, List.of(ACCOUNT_1, ACCOUNT_2));
    }

    @Test
    public void taprootWallet() throws Exception {
        changeInAnotherPage("one", "two", 0, 1, GAP_LIMIT, List.of(Wallet::addTaprootChildWallet));
    }

    @Test
    public void privateWallet() throws Exception {
        changeInAnotherPage("one", "two", 0, 1, GAP_LIMIT, List.of(Wallet::addMwebChildWallet));
    }

    @Test
    public void passwordTakenAway() throws Exception {
        changeInAnotherPage("one", null, 0, 1, GAP_LIMIT, List.of(ACCOUNT_1));
    }

    @Test
    public void passwordSetForTheFirstTime() throws Exception {
        changeInAnotherPage(null, "two", 0, 1, GAP_LIMIT, List.of(ACCOUNT_1));
    }

    @Test
    public void walletWithPassphrase() throws Exception {
        Keystore keystore = seedKeystore(PASSPHRASE);
        Assertions.assertTrue(keystore.getSeed().needsPassphrase());
        openTwoPagesAndChange(new OpenWallet(keystore, "one", List.of(ACCOUNT_1)), "two", 0, 1, GAP_LIMIT, 2);
    }

    @Test
    public void walletFromPrivateKey() throws Exception {
        MasterPrivateExtendedKey masterKey = new MasterPrivateExtendedKey(Utils.hexToBytes(String.format("%064x", 5)), Utils.hexToBytes(String.format("%064x", 6)));
        Keystore keystore = Keystore.fromMasterPrivateExtendedKey(masterKey, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation());
        openTwoPagesAndChange(new OpenWallet(keystore, "one", List.of(ACCOUNT_1)), "two", 0, 1, GAP_LIMIT, 2);
    }

    /** One save changes the password and something that rebuilds the account, with the LitVM key standing with the master wallet. */
    @Test
    public void passwordAndGapLimitTogether() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        SettingsWalletForm form = wallet.settings(1);
        GAP_LIMIT.accept(form);
        wallet.changePassword(form, "two");
        wallet.assertOpensWithPresentPassword(2);
    }

    @Test
    public void passwordChangedInOnePageAndThenInTheOther() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        SettingsWalletForm firstForm = wallet.settings(0);
        SettingsWalletForm secondForm = wallet.settings(1);
        wallet.changePassword(firstForm, "two");
        wallet.changePassword(secondForm, "three");
        wallet.apply(firstForm, LABEL);
        wallet.assertOpensWithPresentPassword(2);
    }

    @Test
    public void unsavedChangesAreDropped() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        SettingsWalletForm firstForm = wallet.settings(0);
        SettingsWalletForm secondForm = wallet.settings(1);
        int gapLimit = secondForm.getWallet().getGapLimit();
        GAP_LIMIT.accept(secondForm);
        wallet.changePassword(firstForm, "two");
        Assertions.assertEquals(gapLimit, secondForm.getWallet().getGapLimit());
        Assertions.assertTrue(secondForm.isCopyCurrent());
        wallet.assertOpensWithPresentPassword(2);
    }

    @Test
    public void accountAddedAfterThePageWasOpened() throws Exception {
        changeWithAddedAccount("one", "two");
    }

    @Test
    public void accountAddedAndPasswordTakenAway() throws Exception {
        changeWithAddedAccount("one", null);
    }

    @Test
    public void accountAddedAndPasswordSetForTheFirstTime() throws Exception {
        changeWithAddedAccount(null, "two");
    }

    /** The account cannot be written with the others yet, so its keys would stay under the old password. */
    @Test
    public void unsavedAccountStopsThePasswordChange() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        SettingsWalletForm form = wallet.settings(0);
        Wallet added = wallet.addAccount(ACCOUNT_1, false);
        added.setLabel("Savings");
        String start = "The account Savings is new and not saved yet. Nothing was changed. Fill in its missing keys in Settings and press Apply";
        String end = ". Then change the password.";
        Assertions.assertEquals(start + ", or right-click its tab and choose Delete Account" + end,
                Assertions.assertThrows(PasswordNotChangedException.class, () -> wallet.changePassword(form, "two")).getMessage());

        //Deleting is not advised where the name does not tell which account is meant
        wallet.masterWallet.setLabel("Savings");
        Assertions.assertEquals(start + end, Assertions.assertThrows(PasswordNotChangedException.class, () -> wallet.changePassword(form, "two")).getMessage());

        wallet.password = "one";
        wallet.storage.saveWallet(added);
        wallet.assertOpensWithPresentPassword(2);
    }

    /** The present password was entered, and the account is saved before the new one is. The page is told of it. */
    @Test
    public void accountAddedWhileTheNewPasswordIsEntered() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        SettingsWalletForm form = wallet.settings(0);
        form.unlockCopy(wallet.key(wallet.storage.getEncryptionKey("one")));
        form.childWalletSaved(wallet.addAccount(ACCOUNT_1, true));

        ECKey newKey = wallet.storage.getEncryptionKey("two");
        Assertions.assertThrows(PasswordNotChangedException.class, () -> form.lockCopy(wallet.key(newKey), ECKey.fromPublicOnly(newKey)));
        wallet.assertOpensWithPresentPassword(2);
    }

    /** As above, where the password is to be taken away, and the page is not told. */
    @Test
    public void accountAddedWhileThePasswordIsTakenAway() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        SettingsWalletForm form = wallet.settings(0);
        form.unlockCopy(wallet.key(wallet.storage.getEncryptionKey("one")));
        wallet.addAccount(ACCOUNT_1, true);

        Assertions.assertThrows(PasswordNotChangedException.class, () -> form.setEncryptionPubKey(Storage.NO_PASSWORD_KEY, false));
        wallet.assertOpensWithPresentPassword(2);
    }

    /** One page replaces a watch only key of its account with a seed, which the page that then changes the password has not seen. */
    @Test
    public void seedImportedInAnotherPage() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        Wallet account = wallet.masterWallet.getChildWallets().getFirst();
        Keystore watchOnly = account.getKeystores().getFirst();
        watchOnly.setSeed(null);
        watchOnly.setSource(KeystoreSource.SW_WATCH);
        SettingsWalletForm form = wallet.settings(0);

        Keystore imported = seedKeystore(4, "");
        wallet.ownSecrets.put(account.getName(), secretOf(imported));
        imported.encrypt(wallet.key(wallet.storage.getEncryptionKey("one")));
        account.getKeystores().set(0, imported);
        wallet.storage.saveWallet(account);
        wallet.changePassword(form, "two");
        wallet.assertOpensWithPresentPassword(2);
    }

    /** As above, the other way round: the page of an account changes the password, and the seed is one of the master wallet. */
    @Test
    public void masterSeedImportedInAnotherPage() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        Keystore watchOnly = wallet.masterWallet.getKeystores().getFirst();
        watchOnly.setSeed(null);
        watchOnly.setSource(KeystoreSource.SW_WATCH);
        SettingsWalletForm form = wallet.settings(1);

        Keystore imported = seedKeystore(4, "");
        wallet.ownSecrets.put(wallet.storage.getWalletFile().getName().replace(".mv.db", ""), secretOf(imported));
        imported.encrypt(wallet.key(wallet.storage.getEncryptionKey("one")));
        wallet.masterWallet.getKeystores().set(0, imported);
        wallet.storage.saveWallet(wallet.masterWallet);
        wallet.changePassword(form, "two");
        wallet.assertOpensWithPresentPassword(2);
    }

    /** A wrong key is not always noticed when a seed is decrypted with it. What comes out is not to be saved in place of the seed. */
    @Test
    public void wrongKeyThatSeemsToOpenTheSeed() throws Exception {
        assertWrongKeyRefused(seedKeystore(""));
    }

    @Test
    public void wrongKeyThatSeemsToOpenThePrivateKey() throws Exception {
        MasterPrivateExtendedKey masterKey = new MasterPrivateExtendedKey(Utils.hexToBytes(String.format("%064x", 5)), Utils.hexToBytes(String.format("%064x", 6)));
        assertWrongKeyRefused(Keystore.fromMasterPrivateExtendedKey(masterKey, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation()));
    }

    private void assertWrongKeyRefused(Keystore keystore) throws Exception {
        OpenWallet wallet = new OpenWallet(keystore, "one", List.of());
        //The LitVM key would refuse most wrong keys before the one that is tested here
        wallet.masterWallet.setLitVmLink(null);
        SettingsWalletForm form = wallet.settings(0);
        Key wrongKey = wrongKeyThatSeemsToOpen(wallet.masterWallet.getKeystores().getFirst());

        Assertions.assertThrows(KeysLockedException.class, () -> form.unlockCopy(wrongKey));
        Assertions.assertTrue(form.getWallet().isEncrypted());
        wallet.assertOpensWithPresentPassword(1);
    }

    /** The other accounts open and can be saved, and the keys of the locked one stay in the file as they are. */
    @Test
    public void accountLockedWithAnotherPassword() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1, ACCOUNT_2));
        wallet.lockAccount(1, "old");
        List<String> passwords = List.of("file: one", wallet.storage.getWalletFile().getName().replace(".mv.db", "") + ": one",
                StandardAccount.ACCOUNT_1.getName() + ": old", StandardAccount.ACCOUNT_2.getName() + ": one");
        Assertions.assertEquals(passwords, wallet.passwordsThatOpen(List.of("one", "old")));

        Storage reopened = new Storage(PersistenceType.DB, wallet.storage.getWalletFile());
        try {
            WalletAndKey walletAndKey = reopened.loadEncryptedWallet("one");
            Wallet master = walletAndKey.getWallet();
            reopened.restorePublicKeysFromSeed(master, walletAndKey.getKey());
            Assertions.assertNotNull(master.getKeystores().getFirst().getExtendedPublicKey());
            for(WalletAndKey account : walletAndKey.getChildWallets().keySet()) {
                Keystore keystore = account.getWallet().getKeystores().getFirst();
                if(account.getWallet().getName().equals(StandardAccount.ACCOUNT_1.getName())) {
                    Assertions.assertThrows(KeysLockedException.class, () -> reopened.restorePublicKeysFromSeed(account.getWallet(), account.getKey()));
                    Assertions.assertNull(keystore.getExtendedPublicKey());
                } else {
                    reopened.restorePublicKeysFromSeed(account.getWallet(), account.getKey());
                    Assertions.assertNotNull(keystore.getExtendedPublicKey());
                }
            }

            //A save in full of the first wallet
            SettingsWalletForm form = new SettingsWalletForm(reopened, master, null);
            GAP_LIMIT.accept(form);
            ECKey encryptionPubKey = reopened.getEncryptionPubKey();
            form.lockCopy(walletAndKey.getKey(), encryptionPubKey);
            form.setEncryptionPubKey(encryptionPubKey, false);
            form.saveAndRefresh();

            //The password is not changed while an account cannot follow
            Assertions.assertThrows(KeysLockedException.class, () -> form.unlockCopy(walletAndKey.getKey()));
            Assertions.assertEquals(encryptionPubKey, reopened.getEncryptionPubKey());
        } finally {
            reopened.closeAndWait();
        }

        Assertions.assertEquals(passwords, wallet.passwordsThatOpen(List.of("one", "old")));
    }

    @Test
    public void wordsWhereKeysAreLockedAtOpening() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1, ACCOUNT_2));
        Wallet master = wallet.masterWallet;
        List<Wallet> accounts = master.getChildWallets();
        KeysLockedException locked = new KeysLockedException(null);
        KeysLockedException rubbish = new KeysLockedException(true, null);
        String notOpened = KeysLockedException.getNotOpenedMessage("Savings", master, locked);
        Assertions.assertTrue(notOpened.startsWith("The password is right for the wallet file Savings, but not for the keys of Deposit. "), notOpened);

        String missing = KeysLockedException.getMissingMessage(master, Map.of(accounts.getFirst(), locked));
        Assertions.assertTrue(missing.startsWith("The account Account #1 could not be opened and is missing from the list. "), missing);
        Assertions.assertTrue(missing.endsWith("Settings of the first account shows them."), missing);
        Map<Wallet, KeysLockedException> both = new LinkedHashMap<>();
        accounts.forEach(account -> both.put(account, locked));
        Assertions.assertTrue(KeysLockedException.getMissingMessage(master, both).startsWith("The accounts Account #1, Account #2 could not be opened and are missing from the list. "));

        //Its own words where the password seemed to fit
        String advice = "Do not receive coins there. If you already have, those coins may still be reachable: keep this wallet file, your present password, all earlier ones and " +
                "the app version you used before. Do not change the password in any version, do not delete anything, and ask us before you do anything else. " +
                "Never give your passwords or seed words to anyone.";
        String one = " was not opened. Your password seems to fit, but what comes out are not its real keys. " +
                "An earlier version may have shown addresses for it that your seed words do not restore. " + advice;
        Assertions.assertEquals("The wallet Savings" + one, KeysLockedException.getNotOpenedMessage("Savings", master, rubbish));
        Assertions.assertEquals("The account Account #1" + one, KeysLockedException.getMissingMessage(master, Map.of(accounts.getFirst(), rubbish)));
        both.put(accounts.getLast(), rubbish);
        Assertions.assertEquals(missing + "\n\nThe account Account #2" + one, KeysLockedException.getMissingMessage(master, both));
        both.put(accounts.getFirst(), rubbish);
        Assertions.assertEquals("The accounts Account #1, Account #2 were not opened. Your password seems to fit, but what comes out are not their real keys. " +
                "An earlier version may have shown addresses for them that your seed words do not restore. " + advice, KeysLockedException.getMissingMessage(master, both));

        master.getKeystores().getFirst().setSeed(null);
        Assertions.assertFalse(KeysLockedException.getMissingMessage(master, Map.of(accounts.getFirst(), locked)).contains("seed words"));
        accounts.clear();
        Assertions.assertTrue(KeysLockedException.getNotOpenedMessage("Savings", master, locked).contains("not for the keys of Savings. "));
        wallet.storage.closeAndWait();
    }

    /** What comes out with a wrong key is not the wallet's own: its seed words would not restore the addresses. */
    @Test
    public void wrongKeyThatSeemsToOpenGivesNoPublicKey() throws Exception {
        MasterPrivateExtendedKey masterKey = new MasterPrivateExtendedKey(Utils.hexToBytes(String.format("%064x", 5)), Utils.hexToBytes(String.format("%064x", 6)));
        for(Keystore keystore : List.of(seedKeystore(""), Keystore.fromMasterPrivateExtendedKey(masterKey, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation()))) {
            OpenWallet wallet = new OpenWallet(keystore, "one", List.of());
            Wallet opened = wallet.masterWallet.copy();
            opened.setLitVmLink(null);
            Keystore locked = opened.getKeystores().getFirst();
            locked.setExtendedPublicKey(null);
            Key wrongKey = wrongKeyThatSeemsToOpen(locked);

            Assertions.assertThrows(KeysLockedException.class, () -> wallet.storage.restorePublicKeysFromSeed(opened, wrongKey));
            Assertions.assertNull(locked.getExtendedPublicKey());
            wallet.storage.closeAndWait();
        }
    }

    /** A seed from an Electrum file was never checked: whatever signs and spaces are in it, the wallet opens. */
    @Test
    public void unusualSeedTextOpens() throws Exception {
        for(String text : List.of("cram swing  cover prefer", "cram-swing cover, prefer", " cram swing", "cram\tswing\r\ncover", "\u3042\u3044 \u00e9t\u00e9")) {
            DeterministicSeed seed = new DeterministicSeed(text, "", 0, DeterministicSeed.Type.ELECTRUM);
            OpenWallet wallet = new OpenWallet(Keystore.fromSeed(seed, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation()), "one", List.of());
            Wallet opened = wallet.masterWallet.copy();
            Keystore keystore = opened.getKeystores().getFirst();
            Object publicKey = keystore.getExtendedPublicKey();
            keystore.setExtendedPublicKey(null);
            wallet.storage.restorePublicKeysFromSeed(opened, wallet.key(wallet.storage.getEncryptionKey("one")));
            Assertions.assertEquals(publicKey, keystore.getExtendedPublicKey(), text);
            wallet.assertOpensWithPresentPassword(1);
        }
    }

    /** Every wrong key is refused, and it is told apart whether decrypting failed or something came out. */
    @Test
    public void rubbishIsRefusedEachTime() throws Exception {
        MasterPrivateExtendedKey masterKey = new MasterPrivateExtendedKey(Utils.hexToBytes(String.format("%064x", 5)), Utils.hexToBytes(String.format("%064x", 6)));
        for(Keystore keystore : List.of(seedKeystore(""), Keystore.fromMasterPrivateExtendedKey(masterKey, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation()))) {
            OpenWallet wallet = new OpenWallet(keystore, "one", List.of());
            wallet.masterWallet.setLitVmLink(null);
            Keystore locked = wallet.masterWallet.getKeystores().getFirst();
            int seemedToFit = 0;
            for(int i = 1; i < 20000; i++) {
                Key wrongKey = new Key(Utils.hexToBytes(String.format("%064x", i)), null, EncryptionType.Deriver.ARGON2);
                boolean fits = seemsToOpen(locked, wrongKey);
                KeysLockedException exception = Assertions.assertThrows(KeysLockedException.class, () -> KeysCheck.decrypt(wallet.masterWallet.copy(), wrongKey));
                Assertions.assertEquals(fits, exception.seemsToFit());
                seemedToFit += fits ? 1 : 0;
            }
            Assertions.assertTrue(seemedToFit > 20, seemedToFit + " keys seemed to fit");
            wallet.storage.closeAndWait();
        }
    }

    /**
     * The file's password seems to open an account that is locked with another one, and addresses made from what came out are stored for it. The file
     * is opened and its first wallet saved in full: everything stored for the account stays as it is.
     */
    @Test
    public void accountThatSeemsToOpenStaysAsItIs() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1, ACCOUNT_2));
        //The app takes the name from the file at each opening
        wallet.masterWallet.setName(wallet.storage.getWalletName(null));
        wallet.storage.saveWallet(wallet.masterWallet);
        Wallet locked = wallet.masterWallet.getChildWallets().getFirst();
        String address = wallet.lockSoThatPasswordSeemsToFit(locked);
        List<String> rows = wallet.rows(StandardAccount.ACCOUNT_1.getName());
        Function<List<String>, List<String>> walletRows = all -> all.stream().filter(row -> row.startsWith("INSERT INTO \"wallet_master\".\"wallet\"")).toList();
        List<String> masterRows = walletRows.apply(wallet.rows("master"));
        assertHasKeyAndAddress(rows, locked, address);
        byte[] salt = wallet.storage.getKeyDeriver().getSalt();

        Storage reopened = new Storage(PersistenceType.DB, wallet.storage.getWalletFile());
        try {
            WalletAndKey walletAndKey = reopened.loadEncryptedWallet("one");
            Wallet master = walletAndKey.getWallet();
            reopened.restorePublicKeysFromSeed(master, walletAndKey.getKey());
            for(WalletAndKey account : walletAndKey.getChildWallets().keySet()) {
                if(account.getWallet().getName().equals(locked.getName())) {
                    KeysLockedException exception = Assertions.assertThrows(KeysLockedException.class, () -> reopened.restorePublicKeysFromSeed(account.getWallet(), account.getKey()));
                    Assertions.assertTrue(exception.seemsToFit());
                } else {
                    reopened.restorePublicKeysFromSeed(account.getWallet(), account.getKey());
                }
            }

            master.setGapLimit(master.getGapLimit() + 5);
            reopened.saveWallet(master);
            Assertions.assertArrayEquals(salt, reopened.getKeyDeriver().getSalt());
        } finally {
            reopened.closeAndWait();
        }

        Assertions.assertEquals(rows, wallet.rows(StandardAccount.ACCOUNT_1.getName()));
        Assertions.assertNotEquals(masterRows, walletRows.apply(wallet.rows("master")), "the first wallet was not saved");
        Assertions.assertEquals(List.of("file: one"), wallet.passwordsThatOpen(List.of("one")).stream().filter(opened -> opened.startsWith("file")).toList());
    }

    /** The same where it is the first wallet: nothing opens, and the file has the rows it had. */
    @Test
    public void firstWalletThatSeemsToOpenStaysAsItIs() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        Wallet locked = wallet.masterWallet;
        locked.setLitVmLink(null);
        //The app takes the name from the file at each opening
        locked.setName(wallet.storage.getWalletName(null));
        String address = wallet.lockSoThatPasswordSeemsToFit(locked);
        List<String> rows = wallet.rows(null);
        assertHasKeyAndAddress(wallet.rows("master"), locked, address);

        Storage reopened = new Storage(PersistenceType.DB, wallet.storage.getWalletFile());
        try {
            WalletAndKey walletAndKey = reopened.loadEncryptedWallet("one");
            Wallet master = walletAndKey.getWallet();
            KeysLockedException exception = Assertions.assertThrows(KeysLockedException.class, () -> reopened.restorePublicKeysFromSeed(master, walletAndKey.getKey()));
            Assertions.assertTrue(exception.seemsToFit());
            Assertions.assertNull(master.getKeystores().getFirst().getExtendedPublicKey());
        } finally {
            reopened.closeAndWait();
        }

        Assertions.assertEquals(rows, wallet.rows(null));
    }

    private static void assertHasKeyAndAddress(List<String> rows, Wallet locked, String address) {
        String stored = String.join("\n", rows).toLowerCase(Locale.ROOT);
        EncryptedData encryptedData = locked.getKeystores().getFirst().getSeed().getEncryptedData();
        Assertions.assertTrue(stored.contains(Utils.bytesToHex(encryptedData.getEncryptedBytes())), "no key");
        Assertions.assertTrue(stored.contains(Utils.bytesToHex(encryptedData.getKeySalt())), "no salt");
        Assertions.assertTrue(stored.contains(address), "no address");
    }

    private static boolean seemsToOpen(Keystore locked, Key key) {
        try {
            locked.copy().decrypt(key);
            return true;
        } catch(RuntimeException e) {
            return false;
        }
    }

    //About one in 256 leaves a valid padding behind
    private static Key wrongKeyThatSeemsToOpen(Keystore locked) {
        for(int i = 1; i < 20000; i++) {
            Key key = new Key(Utils.hexToBytes(String.format("%064x", i)), null, EncryptionType.Deriver.ARGON2);
            try {
                locked.copy().decrypt(key);
                return key;
            } catch(RuntimeException e) {
                //Noticed, as most are
            }
        }

        throw new IllegalStateException("No such key found");
    }

    /** The app's own check refuses the seeds of standard Electrum wallets, which are good all the same. */
    @Test
    public void electrumSeed() throws Exception {
        DeterministicSeed seed = new DeterministicSeed("cram swing cover prefer miss modify ritual silly deliver chunk behind inform able", "", 0, DeterministicSeed.Type.ELECTRUM);
        Assertions.assertThrows(MnemonicException.class, seed::check);
        OpenWallet wallet = new OpenWallet(Keystore.fromSeed(seed, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation()), "one", List.of(ACCOUNT_1));
        wallet.changePassword(wallet.settings(0), "two");
        wallet.assertOpensWithPresentPassword(2);
    }

    @Test
    public void multisigWithOneSeed() throws Exception {
        List<Keystore> keystores = new ArrayList<>();
        for(int entropy : List.of(3, 4)) {
            DeterministicSeed seed = new DeterministicSeed(Utils.hexToBytes(String.format("%032x", entropy)), "", 0);
            Keystore keystore = Keystore.fromSeed(seed, PolicyType.MULTI_HD, ScriptType.P2WSH.getDefaultDerivation());
            keystore.setLabel("Keystore " + entropy);
            keystores.add(keystore);
        }
        keystores.getLast().setSeed(null);
        keystores.getLast().setSource(KeystoreSource.SW_WATCH);

        OpenWallet wallet = new OpenWallet(PolicyType.MULTI_HD, ScriptType.P2WSH, keystores, "one", List.of());
        wallet.changePassword(wallet.settings(0), "two");
        wallet.assertOpensWithPresentPassword(1);
    }

    private void changeWithAddedAccount(String password, String newPassword) throws Exception {
        OpenWallet wallet = new OpenWallet(password, List.of());
        SettingsWalletForm form = wallet.settings(0);
        wallet.addAccount(ACCOUNT_1, true);
        wallet.changePassword(form, newPassword);
        wallet.assertOpensWithPresentPassword(2);
    }

    /** The safety net: a page that was not told of the new password saves nothing, also after Revert. */
    @Test
    public void pageWithOldKeysSavesNothing() throws Exception {
        pagesAreTold = false;
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        SettingsWalletForm firstForm = wallet.settings(0);
        SettingsWalletForm secondForm = wallet.settings(1);
        wallet.changePassword(firstForm, "two");

        ECKey filePubKey = wallet.storage.getEncryptionPubKey();
        GAP_LIMIT.accept(secondForm);
        Assertions.assertFalse(secondForm.isCopyCurrent());
        Assertions.assertThrows(StorageException.class, () -> secondForm.setEncryptionPubKey(Storage.NO_PASSWORD_KEY, true));
        Assertions.assertEquals(filePubKey, wallet.storage.getEncryptionPubKey());
        Assertions.assertEquals(SettingsWalletForm.KEYS_MISMATCH, Assertions.assertThrows(StorageException.class, secondForm::saveAndRefresh).getMessage());
        secondForm.revert();
        Assertions.assertThrows(StorageException.class, secondForm::saveAndRefresh);
        wallet.assertOpensWithPresentPassword(2);
    }

    /** The new password was set on the file, but nothing was written. */
    private SettingsWalletForm failToChangePassword(OpenWallet wallet) {
        SettingsWalletForm form = wallet.settings(1);
        GAP_LIMIT.accept(form);
        wallet.savingFails = true;
        IOException failure = Assertions.assertThrows(IOException.class, () -> wallet.changePassword(form, "two"));
        wallet.savingFails = false;
        //A failure after the change began now gives the second text (the state is not known), not the old wording. These wallets have a seed and this is a change, not a removal.
        Assertions.assertEquals(SettingsWalletForm.changeNotCompleteText(true, false), form.getSaveError(failure));
        return form;
    }

    @Test
    public void failedSaveThenRevertThenApply() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        SettingsWalletForm form = failToChangePassword(wallet);

        form.revert();
        GAP_LIMIT.accept(form);
        Assertions.assertFalse(form.isCopyCurrent());
        ECKey pubKey = wallet.storage.getEncryptionPubKey();
        StorageException refusal = Assertions.assertThrows(StorageException.class, () -> form.setEncryptionPubKey(pubKey, false));
        Assertions.assertEquals(SettingsWalletForm.KEYS_MISMATCH, refusal.getMessage());
        Assertions.assertEquals(SettingsWalletForm.KEYS_MISMATCH, form.getSaveError(refusal));
        Assertions.assertEquals(SettingsWalletForm.KEYS_MISMATCH, Assertions.assertThrows(StorageException.class, form::saveAndRefresh).getMessage());

        wallet.password = "one";
        wallet.assertOpensWithPresentPassword(2);
    }

    @Test
    public void failedSaveThenApplyAgain() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1, ACCOUNT_2));
        SettingsWalletForm form = failToChangePassword(wallet);
        wallet.save(form);
        wallet.assertOpensWithPresentPassword(3);
    }

    @Test
    public void failedSaveThenAThirdPassword() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1, ACCOUNT_2));
        SettingsWalletForm form = failToChangePassword(wallet);
        wallet.changePassword(form, "three");
        wallet.assertOpensWithPresentPassword(3);
    }

    /** The wallet's history is written after the failed save. The file and the seeds each still open with one of the two passwords, but not with the same one. */
    @Test
    public void failedSaveThenUpdate() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        failToChangePassword(wallet);
        wallet.storage.updateWallet(wallet.masterWallet);
        wallet.awaitWritten(wallet.masterWallet);

        List<String> opened = wallet.passwordsThatOpen(List.of("one", "two"));
        Assertions.assertEquals(List.of("two", "one", "one"), opened.stream().map(entry -> entry.substring(entry.lastIndexOf(' ') + 1)).toList(),
                "after a failed save, opened with " + opened);
    }

    /**
     * The same wallet file is open twice (a second connection still holds it) when a password change is applied in a settings page.
     * A password change replaces the file, which cannot be done while another connection holds it, so the change is refused and the
     * file and every seed go on opening with the one present password.
     */
    @Test
    public void passwordChangeWithTheFileHeldTwice() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        Storage second = wallet.holdFileOpenAgain();
        try {
            SettingsWalletForm form = wallet.settings(0);
            try {
                wallet.changePassword(form, "two");
            } catch(Exception refused) {
                //The change is refused while the file is held twice; the file is read below for what actually opens it
            }
        } finally {
            second.closeAndWait();
        }

        //The file and both seeds still open with the present password
        wallet.password = "one";
        wallet.assertOpensWithPresentPassword(2);
    }

    @Test
    public void firstPasswordWithTheFileHeldTwice() throws Exception {
        OpenWallet wallet = new OpenWallet(null, List.of(ACCOUNT_1));
        Storage second = wallet.holdFileOpenAgain();
        try {
            SettingsWalletForm form = wallet.settings(0);
            try {
                wallet.changePassword(form, "two");
            } catch(Exception refused) {
            }
        } finally {
            second.closeAndWait();
        }

        //The file is still unencrypted and both seeds open without a password
        wallet.password = null;
        wallet.assertOpensWithPresentPassword(2);
    }

    @Test
    public void passwordRemovedWithTheFileHeldTwice() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        Storage second = wallet.holdFileOpenAgain();
        try {
            SettingsWalletForm form = wallet.settings(0);
            try {
                wallet.changePassword(form, null);
            } catch(Exception refused) {
            }
        } finally {
            second.closeAndWait();
        }

        //The file keeps the present password and both seeds go on opening with it
        wallet.password = "one";
        wallet.assertOpensWithPresentPassword(2);
    }

    @Test
    public void backupsStayAfterAFailedSave() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        File backup = wallet.backup();
        wallet.deleteBackups = true;
        failToChangePassword(wallet);
        wallet.storage.updateWallet(wallet.masterWallet);
        wallet.awaitWritten(wallet.masterWallet);
        Assertions.assertTrue(backup.exists(), "the backup was deleted");
        wallet.storage.closeAndWait();
    }

    /** The file may then hold no seed at all, so that the backup is the only copy of it. */
    @Test
    public void backupsStayAfterASaveThatFailedHalfway() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        File backup = wallet.backup();
        SettingsWalletForm form = wallet.settings(0);
        GAP_LIMIT.accept(form);
        wallet.deleteBackups = true;
        wallet.savingFailsHalfway = true;
        Exception failure = Assertions.assertThrows(Exception.class, () -> wallet.changePassword(form, "two"));
        wallet.savingFailsHalfway = false;
        //A failure after the change began now gives the second text (the state is not known), not the old wording. These wallets have a seed and this is a change, not a removal.
        Assertions.assertEquals(SettingsWalletForm.changeNotCompleteText(true, false), form.getSaveError(failure));

        wallet.storage.updateWallet(wallet.masterWallet);
        wallet.awaitWritten(wallet.masterWallet);
        wallet.storage.closeAndWait();
        Assertions.assertTrue(backup.exists(), "the backup was deleted");

        Storage backupStorage = new Storage(PersistenceType.DB, backup);
        try {
            WalletAndKey walletAndKey = backupStorage.loadEncryptedWallet("one");
            Keystore keystore = walletAndKey.getWallet().getKeystores().getFirst();
            keystore.decrypt(walletAndKey.getKey());
            Assertions.assertEquals(wallet.secret, secretOf(keystore));
        } finally {
            backupStorage.closeAndWait();
        }
    }

    /** One write changes everything there is, so the backups are not needed once it is done. */
    @Test
    public void backupsAreDeletedAfterASave() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        wallet.setLink(LitVmLink.fromWalletSeed(seedKeystore("").getSeed(), 0));
        File backup = wallet.backup();
        wallet.deleteBackups = true;
        SettingsWalletForm form = wallet.settings(0);
        wallet.changePassword(form, "two");
        Assertions.assertFalse(backup.exists());
        Assertions.assertNull(form.getBackupsKept());
        wallet.assertOpensWithPresentPassword(1);
    }

    /** The accounts are written one after the other, and a write that fails is only logged. */
    @Test
    public void backupsStayWhereAnAccountIsNotWritten() throws Exception {
        for(int failing : List.of(1, 2)) {
            OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1, ACCOUNT_2));
            File backup = wallet.backup();
            wallet.deleteBackups = true;
            wallet.failingUpdate = wallet.masterWallet.getChildWallets().get(failing - 1);
            SettingsWalletForm form = wallet.settings(0);
            wallet.changePassword(form, "two");
            wallet.storage.closeAndWait();
            Assertions.assertTrue(backup.exists(), "the backup was deleted");
            Assertions.assertEquals(SettingsWalletForm.BACKUPS_KEPT, form.getBackupsKept());

            Storage backupStorage = new Storage(PersistenceType.DB, backup);
            try {
                WalletAndKey walletAndKey = backupStorage.loadEncryptedWallet("one");
                backupStorage.restorePublicKeysFromSeed(walletAndKey.getWallet(), walletAndKey.getKey());
                for(WalletAndKey account : walletAndKey.getChildWallets().keySet()) {
                    backupStorage.restorePublicKeysFromSeed(account.getWallet(), account.getKey());
                }
                Assertions.assertEquals(2, walletAndKey.getChildWallets().size());
            } finally {
                backupStorage.closeAndWait();
            }
        }
    }

    @Test
    public void backupsStayWhereMoreThanThePasswordChanges() throws Exception {
        for(Consumer<SettingsWalletForm> change : List.of(GAP_LIMIT, LABEL)) {
            OpenWallet wallet = new OpenWallet("one", List.of());
            wallet.setLink(null);
            assertBackupsStay(wallet, "two", change, SettingsWalletForm.BACKUPS_KEPT);
        }

        //A separate LitVM key is written on its own
        assertBackupsStay(new OpenWallet("one", List.of()), "two", form -> {}, SettingsWalletForm.BACKUPS_KEPT);
        assertBackupsStay(new OpenWallet(null, List.of()), "two", form -> {}, SettingsWalletForm.BACKUPS_WITHOUT_PASSWORD_KEPT);
    }

    private void assertBackupsStay(OpenWallet wallet, String newPassword, Consumer<SettingsWalletForm> change, String words) throws Exception {
        File backup = wallet.backup();
        wallet.deleteBackups = true;
        SettingsWalletForm form = wallet.settings(0);
        change.accept(form);
        wallet.changePassword(form, newPassword);
        Assertions.assertTrue(backup.exists(), "the backup was deleted");
        Assertions.assertEquals(words, form.getBackupsKept());
        wallet.assertOpensWithPresentPassword(1);
    }

    @Test
    public void newAccountGetsNoLink() throws Exception {
        for(Function<Wallet, Wallet> account : List.of(ACCOUNT_1, Wallet::addTaprootChildWallet, Wallet::addMwebChildWallet)) {
            OpenWallet wallet = new OpenWallet("one", List.of());
            Wallet added = wallet.addAccount(account, true);
            Assertions.assertNull(added.getLitVmLink());
            Assertions.assertNotNull(wallet.masterWallet.getLitVmLink());
            wallet.changePassword(wallet.settings(0), "two");
            wallet.assertOpensWithPresentPassword(2);
            Assertions.assertEquals(1, wallet.linkRows().size());
        }
    }

    /** Earlier versions gave each new account a copy of the link, and a password change wrote only the one of the master wallet anew. */
    @Test
    public void copiedLinkFollowsThePassword() throws Exception {
        for(int page : List.of(0, 1, 2)) {
            OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1, ACCOUNT_2));
            wallet.addOldLink(1, "one");
            wallet.changePassword(wallet.settings(page), "two");
            wallet.assertOpensWithPresentPassword(3);
            Assertions.assertEquals(2, wallet.linkRows().size());
        }
    }

    @Test
    public void copiedLinkOfAnEarlierPasswordStaysAsItIs() throws Exception {
        for(String newPassword : Arrays.asList("two", null)) {
            OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1, ACCOUNT_2));
            Object locked = wallet.addOldLink(1, "old").getEncryptedData();
            SettingsWalletForm form = wallet.settings(0);
            wallet.changePassword(form, newPassword);
            wallet.apply(form, GAP_LIMIT);
            Assertions.assertEquals(locked, form.getMasterWallet().getChildWallets().getFirst().getLitVmLink().getEncryptedData());
            wallet.assertOpensWithPresentPassword(3);
            Assertions.assertEquals(2, wallet.linkRows().size());
        }
    }

    /** The account's own keys decide whether it opens. */
    @Test
    public void accountWithACopiedLinkOfAnEarlierPasswordOpens() throws Exception {
        for(String password : Arrays.asList("one", null)) {
            OpenWallet wallet = new OpenWallet(password, List.of(ACCOUNT_1, ACCOUNT_2));
            wallet.addOldLink(1, "old");
            wallet.assertOpensWithPresentPassword(3);
        }
    }

    /** The accounts open, and the password is not changed over the head of the link. After unlinking it can be. */
    @Test
    public void linkInUseLockedWithAnEarlierPassword() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        wallet.setLink(LitVmLink.fromPrivateKey(LITVM_KEY).encrypt(wallet.key(wallet.storage.getEncryptionKey("old"))));
        wallet.staleLinks.add(wallet.storage.getWalletFile().getName().replace(".mv.db", ""));
        Key key = wallet.key(wallet.storage.getEncryptionKey("one"));
        Object locked = wallet.masterWallet.getLitVmLink().getEncryptedData();
        Assertions.assertTrue(LitVmLinks.isLocked(wallet.masterWallet, key));
        Assertions.assertTrue(LitVmLinks.isLocked(wallet.masterWallet, null));

        SettingsWalletForm form = wallet.settings(1);
        ECKey filePubKey = wallet.storage.getEncryptionPubKey();
        PasswordNotChangedException refusal = Assertions.assertThrows(PasswordNotChangedException.class, () -> form.unlockCopy(key));
        Assertions.assertEquals(PasswordNotChangedException.LITVM_LOCKED, refusal.getMessage());
        Assertions.assertTrue(form.getWallet().isEncrypted());
        Assertions.assertEquals(filePubKey, wallet.storage.getEncryptionPubKey());

        //Adding an account would decrypt the open wallet and encrypt it again
        Assertions.assertEquals(LitVmLinks.LOCKED, Assertions.assertThrows(StorageException.class, () -> KeysCheck.check(wallet.masterWallet, key)).getMessage());
        Assertions.assertTrue(KeysCheck.isLocked(wallet.masterWallet));
        Assertions.assertEquals(locked, wallet.masterWallet.getLitVmLink().getEncryptedData());

        LitVmLinks.unlink(wallet.masterWallet, wallet.storage);
        wallet.tellLinksChanged(wallet.masterWallet);
        wallet.changePassword(form, "two");
        wallet.assertOpensWithPresentPassword(2);
        Assertions.assertEquals(List.of(), wallet.linkRows());
    }

    /** The keys would get the new password and the link would keep the old one. An account can be added all the same. */
    @Test
    public void linkInUseLockedInAFileWithoutPassword() throws Exception {
        OpenWallet wallet = new OpenWallet(null, List.of(ACCOUNT_1));
        wallet.setLink(LitVmLink.fromPrivateKey(LITVM_KEY).encrypt(wallet.key(wallet.storage.getEncryptionKey("old"))));
        Object locked = wallet.masterWallet.getLitVmLink().getEncryptedData();
        Assertions.assertFalse(wallet.storage.needsPassword(wallet.masterWallet));
        Wallet added = wallet.addAccount(ACCOUNT_2, true);
        Assertions.assertNull(added.getLitVmLink());

        SettingsWalletForm form = wallet.settings(0);
        ECKey newKey = wallet.storage.getEncryptionKey("two");
        PasswordNotChangedException refusal = Assertions.assertThrows(PasswordNotChangedException.class, () -> form.lockCopy(wallet.key(newKey), ECKey.fromPublicOnly(newKey)));
        Assertions.assertEquals(PasswordNotChangedException.LITVM_LOCKED, refusal.getMessage());
        Assertions.assertFalse(KeysCheck.isLocked(form.getWallet()));
        Assertions.assertEquals(Storage.NO_PASSWORD_KEY, wallet.storage.getEncryptionPubKey());
        Assertions.assertEquals(locked, wallet.masterWallet.getLitVmLink().getEncryptedData());

        LitVmLinks.unlink(wallet.masterWallet, wallet.storage);
        wallet.tellLinksChanged(wallet.masterWallet);
        wallet.changePassword(form, "two");
        wallet.assertOpensWithPresentPassword(3);
    }

    /** A write that waits for the wallet file reads the link from the open wallet, so it may not be missing there for a moment. */
    @Test
    public void linkStaysInPlaceWhileAnAccountIsAdded() throws Exception {
        OpenWallet wallet = new OpenWallet(null, List.of());
        LitVmLink link = wallet.masterWallet.getLitVmLink();
        Wallet added = SameSeedChildWallets.addWithoutLink(wallet.masterWallet, master -> {
            Assertions.assertSame(link, master.getLitVmLink());
            return ACCOUNT_1.apply(master);
        });
        Assertions.assertNull(added.getLitVmLink());
        Assertions.assertSame(link, wallet.masterWallet.getLitVmLink());
        Assertions.assertEquals(LITVM_KEY, Utils.bytesToHex(link.getSecretBytes()));
        wallet.storage.closeAndWait();
    }

    /** The storage says so already before the wallet is saved without a password, and also where that fails. */
    @Test
    public void lockedKeysNeedAPasswordWhateverTheFileHas() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        Assertions.assertTrue(wallet.storage.needsPassword(wallet.masterWallet));
        wallet.storage.setEncryptionPubKey(Storage.NO_PASSWORD_KEY);
        Assertions.assertTrue(wallet.storage.needsPassword(wallet.masterWallet));
        wallet.storage.closeAndWait();
    }

    /** An export is encrypted with what was typed. */
    @Test
    public void wrongPasswordForAWalletWithoutKeysOfItsOwn() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        Wallet copy = wallet.masterWallet.copy();
        copy.getKeystores().getFirst().setSeed(null);
        copy.getKeystores().getFirst().setSource(KeystoreSource.SW_WATCH);
        Assertions.assertTrue(copy.isEncrypted());
        Assertions.assertEquals(Storage.INCORRECT_PASSWORD, Assertions.assertThrows(KeyCrypterException.class, () -> wallet.storage.decryptWallet(copy, "wrong")).getMessage());
        wallet.storage.decryptWallet(copy, "one");
        Assertions.assertFalse(copy.isEncrypted());
        wallet.storage.closeAndWait();
    }

    /** What comes out with a wrong key is told by the address of the link. */
    @Test
    public void linkThatOnlySeemsToOpenStaysLocked() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        LitVmLink link = LitVmLink.fromPrivateKey(LITVM_KEY);
        Key fileKey = wallet.key(wallet.storage.getEncryptionKey("one"));
        LitVmLink locked = null;
        for(int i = 1; i < 20000 && locked == null; i++) {
            LitVmLink candidate = link.encrypt(new Key(Utils.hexToBytes(String.format("%064x", i)), fileKey.getSalt(), EncryptionType.Deriver.ARGON2));
            try {
                candidate.decrypt(fileKey);
                locked = candidate;
            } catch(RuntimeException e) {
                //Noticed, as most are
            }
        }
        Assertions.assertNotNull(locked);

        Wallet copy = wallet.masterWallet.copy();
        copy.setLitVmLink(locked);
        Assertions.assertTrue(LitVmLinks.isLocked(copy, fileKey));
        KeysCheck.decrypt(copy, fileKey);
        Assertions.assertFalse(KeysCheck.isLocked(copy));
        Assertions.assertEquals(locked.getEncryptedData(), copy.getLitVmLink().getEncryptedData());
        wallet.storage.closeAndWait();
    }

    /** No key of it is left in the file, whichever wallet holds a copy, and a page that was open does not bring it back. */
    @Test
    public void unlinkReachesEveryAccount() throws Exception {
        for(String password : Arrays.asList("one", null)) {
            for(int page : List.of(0, 1)) {
                OpenWallet wallet = new OpenWallet(password, List.of(ACCOUNT_1, ACCOUNT_2));
                wallet.addOldLink(1, password);
                wallet.addOldLink(2, "old");
                SettingsWalletForm form = wallet.settings(page);
                LitVmLinks.unlink(wallet.masterWallet, wallet.storage);
                wallet.awaitWritten(wallet.masterWallet);
                wallet.tellLinksChanged(wallet.masterWallet);
                wallet.apply(form, GAP_LIMIT);
                wallet.changePassword(form, "two");
                wallet.assertOpensWithPresentPassword(3);
                Assertions.assertEquals(List.of(), wallet.linkRows());
            }
        }
    }

    @Test
    public void otherAccountIsNamedWhereItIsUnlinked() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1, ACCOUNT_2));
        wallet.addOldLink(1, "one");
        Assertions.assertEquals("", LitVmLinks.getOtherAccounts(wallet.masterWallet));
        LitVmLink other = LitVmLink.fromPrivateKey(String.format("%064x", 8));
        wallet.masterWallet.getChildWallets().getLast().setLitVmLink(other);
        Assertions.assertEquals("This wallet file also holds the key of another LitVM account, which is removed too:\n" + other.getAddress() + " (in Account #2)",
                LitVmLinks.getOtherAccounts(wallet.masterWallet));
        wallet.storage.closeAndWait();
    }

    /** The app names the account, as where the file has a password. */
    @Test
    public void accountLockedInAFileWithoutPassword() throws Exception {
        OpenWallet wallet = new OpenWallet(null, List.of(ACCOUNT_1, ACCOUNT_2));
        Wallet locked = wallet.masterWallet.getChildWallets().getFirst();
        locked.encrypt(wallet.key(wallet.storage.getEncryptionKey("old")));
        wallet.storage.saveWallet(locked);
        wallet.storage.closeAndWait();

        Storage reopened = new Storage(PersistenceType.DB, wallet.storage.getWalletFile());
        try {
            WalletAndKey walletAndKey = reopened.loadUnencryptedWallet();
            reopened.restorePublicKeysFromSeed(walletAndKey.getWallet(), null);
            for(WalletAndKey account : walletAndKey.getChildWallets().keySet()) {
                if(account.getWallet().getName().equals(locked.getName())) {
                    KeysLockedException exception = Assertions.assertThrows(KeysLockedException.class, () -> reopened.restorePublicKeysFromSeed(account.getWallet(), account.getKey()));
                    Assertions.assertTrue(KeysLockedException.getMissingMessage(walletAndKey.getWallet(), Map.of(account.getWallet(), exception)).startsWith("The account Account #1 could not be opened"));
                } else {
                    reopened.restorePublicKeysFromSeed(account.getWallet(), account.getKey());
                }
            }
        } finally {
            reopened.closeAndWait();
        }
    }

    /** A new wallet for another coin, an export and a signature are all made from what this gives. */
    @Test
    public void wrongPasswordThatSeemsToOpenTheKeys() throws Exception {
        MasterPrivateExtendedKey masterKey = new MasterPrivateExtendedKey(Utils.hexToBytes(String.format("%064x", 5)), Utils.hexToBytes(String.format("%064x", 6)));
        for(Keystore keystore : List.of(seedKeystore(""), Keystore.fromMasterPrivateExtendedKey(masterKey, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation()))) {
            OpenWallet wallet = new OpenWallet(keystore, "one", List.of());
            Wallet opened = wallet.masterWallet.copy();
            opened.decrypt(wallet.key(wallet.storage.getEncryptionKey("one")));
            Keystore original = opened.getKeystores().getFirst();
            for(String typed : List.of("wrong", "one")) {
                Key typedKey = wallet.key(wallet.storage.getEncryptionKey(typed));
                Keystore locked;
                int i = 1;
                do {
                    locked = original.copy();
                    locked.encrypt(new Key(Utils.hexToBytes(String.format("%064x", i++)), typedKey.getSalt(), EncryptionType.Deriver.ARGON2));
                } while(!seemsToOpen(locked, typedKey));

                Wallet copy = wallet.masterWallet.copy();
                copy.getKeystores().set(0, locked);
                if(typed.equals("one")) {
                    Assertions.assertTrue(Assertions.assertThrows(KeysLockedException.class, () -> wallet.storage.decryptWallet(copy, typed)).seemsToFit());
                } else {
                    Assertions.assertEquals(Storage.INCORRECT_PASSWORD, Assertions.assertThrows(KeyCrypterException.class, () -> wallet.storage.decryptWallet(copy, typed)).getMessage());
                }
            }
            wallet.storage.closeAndWait();
        }
    }

    @Test
    public void failedSaveWithoutPasswordChangeKeepsItsReason() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        SettingsWalletForm form = wallet.settings(0);
        GAP_LIMIT.accept(form);
        wallet.savingFails = true;
        Assertions.assertEquals("disk full", form.getSaveError(Assertions.assertThrows(IOException.class, () -> wallet.save(form))));
        wallet.storage.closeAndWait();
    }

    @Test
    public void passwordOpensTheFileButNotTheKeys() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of());
        Assertions.assertThrows(KeyCrypterException.class, () -> wallet.storage.decryptWallet(wallet.masterWallet.copy(), "two"));

        wallet.storage.setEncryptionPubKey(ECKey.fromPublicOnly(wallet.storage.getEncryptionKey("two")));
        KeysLockedException locked = Assertions.assertThrows(KeysLockedException.class, () -> wallet.storage.decryptWallet(wallet.masterWallet.copy(), "two"));
        Assertions.assertEquals("This password opens the wallet but not its keys. They may still be locked with your previous password. " +
                "Keep this file and all backups, and change nothing in Settings. " +
                "Until this is solved, do not receive more coins with this wallet: you may not be able to send them.", locked.getMessage());
        Assertions.assertThrows(KeyCrypterException.class, () -> wallet.storage.decryptWallet(wallet.masterWallet.copy(), "three"));

        Wallet copy = wallet.masterWallet.copy();
        wallet.storage.decryptWallet(copy, "one");
        Assertions.assertEquals(wallet.secret, secretOf(copy.getKeystores().getFirst()));
        wallet.storage.closeAndWait();
    }

    /** Both pages are open when the password changes in the first; then something else is applied in the second. */
    private void changeInAnotherPage(String password, String newPassword, int first, int second, Consumer<SettingsWalletForm> change,
                                            List<Function<Wallet, Wallet>> accounts) throws Exception {
        openTwoPagesAndChange(new OpenWallet(password, accounts), newPassword, first, second, change, accounts.size() + 1);
    }

    private void openTwoPagesAndChange(OpenWallet wallet, String newPassword, int first, int second, Consumer<SettingsWalletForm> change, int accounts) throws Exception {
        SettingsWalletForm firstForm = wallet.settings(first);
        SettingsWalletForm secondForm = wallet.settings(second);
        wallet.changePassword(firstForm, newPassword);
        wallet.apply(secondForm, change);
        wallet.assertOpensWithPresentPassword(accounts);
    }
}
