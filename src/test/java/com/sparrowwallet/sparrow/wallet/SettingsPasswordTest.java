package com.sparrowwallet.sparrow.wallet;

import com.google.common.eventbus.Subscribe;
import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.crypto.ECKey;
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
import com.sparrowwallet.sparrow.SparrowWallet;
import com.sparrowwallet.sparrow.event.WalletFilePasswordChangedEvent;
import com.sparrowwallet.sparrow.event.WalletLabelChangedEvent;
import com.sparrowwallet.sparrow.io.KeysLockedException;
import com.sparrowwallet.sparrow.io.PersistenceType;
import com.sparrowwallet.sparrow.io.Storage;
import com.sparrowwallet.sparrow.io.StorageException;
import com.sparrowwallet.sparrow.io.WalletAndKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    private static final String LITVM_KEY = String.format("%064x", 7);
    private static final Consumer<SettingsWalletForm> GAP_LIMIT = form -> form.gapLimitChanged(form.getWallet().getGapLimit() + 5);
    private static final Consumer<SettingsWalletForm> LABEL = form -> form.getWallet().getKeystores().getFirst().setLabel("Renamed");

    @BeforeAll
    public static void setUpAll() {
        System.setProperty(SparrowWallet.APP_HOME_PROPERTY, tempHome.toString());
    }

    @AfterAll
    public static void tearDownAll() {
        System.clearProperty(SparrowWallet.APP_HOME_PROPERTY);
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
        private final Storage storage = new Storage(PersistenceType.DB, new File(tempHome.toFile(), "password-" + System.nanoTime() + ".mv.db")) {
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
        };
        private final Wallet masterWallet = new Wallet("password");
        private final String secret;
        private final Map<String, String> ownSecrets = new HashMap<>();     //of the accounts whose seed is not the one of the master wallet, by name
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
                masterWallet.decrypt(key(storage.getEncryptionKey(password)));
            }
            Wallet childWallet = account.apply(masterWallet);
            encrypt(masterWallet, password);
            if(save) {
                storage.saveWallet(childWallet);
            }
            return childWallet;
        }

        /** Locks the keys of the account in the file with another password than the one the file has. */
        void lockAccount(int index, String otherPassword) throws Exception {
            Wallet childWallet = masterWallet.getChildWallets().get(index - 1);
            childWallet.decrypt(key(storage.getEncryptionKey(password)));
            childWallet.encrypt(key(storage.getEncryptionKey(otherPassword)));
            storage.saveWallet(childWallet);
        }

        /** Applies a password change in the form, as the settings page does. */
        void changePassword(SettingsWalletForm form, String newPassword) throws Exception {
            if(password != null) {
                form.unlockCopy(key(storage.getEncryptionKey(password)));
            }
            password = newPassword;
            save(form);
        }

        /** Applies a change in the form with the present password. The page may refuse to save for this one reason, and then the file is to be as it was. */
        void apply(SettingsWalletForm form, Consumer<SettingsWalletForm> change) throws Exception {
            change.accept(form);
            try {
                save(form);
            } catch(StorageException e) {
                Assertions.assertEquals(SettingsWalletForm.KEYS_MISMATCH, e.getMessage());
            }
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
            for(SettingsWalletForm openForm : openForms) {
                masterCopy(openForm).setLitVmLink(liveMaster.getLitVmLink().copy());
            }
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

        private Wallet masterCopy(SettingsWalletForm form) {
            return form.getWallet().isMasterWallet() ? form.getWallet() : form.getWallet().getMasterWallet();
        }

        /** Closes the file, opens it with the present password, and reads every secret with it. */
        void assertOpensWithPresentPassword(int accounts) throws Exception {
            storage.closeAndWait();
            Storage reopened = new Storage(PersistenceType.DB, storage.getWalletFile());
            try {
                WalletAndKey walletAndKey = password == null ? reopened.loadUnencryptedWallet() : reopened.loadEncryptedWallet(password);
                List<Wallet> wallets = new ArrayList<>(List.of(walletAndKey.getWallet()));
                wallets.addAll(walletAndKey.getWallet().getChildWallets());
                Assertions.assertEquals(accounts, wallets.size());

                List<String> wrong = new ArrayList<>();
                for(Wallet wallet : wallets) {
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
                LitVmLink link = walletAndKey.getWallet().getLitVmLink();
                if(!opens(link.isEncrypted(), () -> LITVM_KEY.equals(Utils.bytesToHex((link.isEncrypted() ? link.decrypt(walletAndKey.getKey()) : link).getSecretBytes())))) {
                    wrong.add("LitVM");
                }
                Assertions.assertEquals(List.of(), wrong, "these do not open with the wallet's password");
            } finally {
                reopened.closeAndWait();
            }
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
        Keystore keystore = seedKeystore("throwaway");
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
        String notOpened = KeysLockedException.getNotOpenedMessage("Savings", master);
        Assertions.assertTrue(notOpened.startsWith("The password is right for the wallet file Savings, but not for the keys of Deposit. "), notOpened);

        String missing = KeysLockedException.getMissingMessage(master, List.of(accounts.getFirst()));
        Assertions.assertTrue(missing.startsWith("The account Account #1 could not be opened and is missing from the list. "), missing);
        Assertions.assertTrue(missing.endsWith("Settings of the first account shows them."), missing);
        Assertions.assertTrue(KeysLockedException.getMissingMessage(master, accounts).startsWith("The accounts Account #1, Account #2 could not be opened and are missing from the list. "));

        master.getKeystores().getFirst().setSeed(null);
        Assertions.assertFalse(KeysLockedException.getMissingMessage(master, accounts).contains("seed words"));
        accounts.clear();
        Assertions.assertTrue(KeysLockedException.getNotOpenedMessage("Savings", master).contains("not for the keys of Savings. "));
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
        Assertions.assertEquals(SettingsWalletForm.SAVE_INCOMPLETE, form.getSaveError(failure));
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
        Assertions.assertEquals(SettingsWalletForm.SAVE_INCOMPLETE, form.getSaveError(failure));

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

    @Test
    public void backupsAreDeletedAfterASave() throws Exception {
        OpenWallet wallet = new OpenWallet("one", List.of(ACCOUNT_1));
        File backup = wallet.backup();
        wallet.deleteBackups = true;
        wallet.changePassword(wallet.settings(0), "two");
        Assertions.assertFalse(backup.exists());
        wallet.assertOpensWithPresentPassword(2);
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
