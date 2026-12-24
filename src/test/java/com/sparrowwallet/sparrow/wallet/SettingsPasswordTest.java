package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.crypto.ECKey;
import com.sparrowwallet.drongo.crypto.EncryptionType;
import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.LitVmLink;
import com.sparrowwallet.drongo.wallet.StandardAccount;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.EventManager;
import com.sparrowwallet.sparrow.SparrowWallet;
import com.sparrowwallet.sparrow.event.WalletLabelChangedEvent;
import com.sparrowwallet.sparrow.io.PersistenceType;
import com.sparrowwallet.sparrow.io.Storage;
import com.sparrowwallet.sparrow.io.StorageException;
import com.sparrowwallet.sparrow.io.WalletAndKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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

    private static final String REFUSED = "Not saved: the wallet's keys do not match its password. Close the app and open it again.";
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

    /** An open wallet file: a master wallet, the accounts added to it, and the password it stands under (null: none). */
    private static class OpenWallet {
        private final Storage storage = new Storage(PersistenceType.DB, new File(tempHome.toFile(), "password-" + System.nanoTime() + ".mv.db"));
        private final Wallet masterWallet = new Wallet("password");
        private final List<SettingsWalletForm> forms = new ArrayList<>();
        private final List<String> words;
        private String password;

        OpenWallet(String password, List<Function<Wallet, Wallet>> accounts) throws Exception {
            masterWallet.setCoin(Coin.LITECOIN);
            masterWallet.setPolicyType(PolicyType.SINGLE_HD);
            masterWallet.setScriptType(ScriptType.P2WPKH);
            DeterministicSeed seed = new DeterministicSeed(Utils.hexToBytes(String.format("%032x", 3)), "", 0);
            words = List.copyOf(seed.getMnemonicCode());
            masterWallet.getKeystores().add(Keystore.fromSeed(seed, PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation()));
            masterWallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, ScriptType.P2WPKH, masterWallet.getKeystores(), null));
            for(Function<Wallet, Wallet> account : accounts) {
                account.apply(masterWallet);
            }
            masterWallet.setLitVmLink(LitVmLink.fromPrivateKey(LITVM_KEY));

            this.password = password;
            setPassword(masterWallet, password);
            storage.saveWallet(masterWallet);
            for(Wallet childWallet : masterWallet.getChildWallets()) {
                storage.saveWallet(childWallet);
            }
        }

        /** The settings page of the account at the index: 0 is the master wallet. */
        SettingsWalletForm settings(int index) {
            Wallet wallet = index == 0 ? masterWallet : masterWallet.getChildWallets().get(index - 1);
            SettingsWalletForm form = new SettingsWalletForm(storage, wallet, null);
            forms.add(form);
            return form;
        }

        private Key key(ECKey fullKey) {
            return new Key(fullKey.getPrivKeyBytes(), storage.getKeyDeriver().getSalt(), EncryptionType.Deriver.ARGON2);
        }

        private void setPassword(Wallet master, String newPassword) throws Exception {
            if(newPassword == null) {
                storage.setEncryptionPubKey(Storage.NO_PASSWORD_KEY);
                return;
            }

            ECKey fullKey = storage.getEncryptionKey(newPassword);
            Key key = key(fullKey);
            master.encrypt(key);
            master.getChildWallets().forEach(childWallet -> childWallet.encrypt(key));
            storage.setEncryptionPubKey(ECKey.fromPublicOnly(fullKey));
        }

        /** Applies a password change in the form, as the settings page does. */
        void changePassword(SettingsWalletForm form, String newPassword) throws Exception {
            if(password != null) {
                Key key = key(storage.getEncryptionKey(password));
                Wallet masterCopy = masterCopy(form);
                masterCopy.decrypt(key);
                masterCopy.getChildWallets().forEach(childWallet -> childWallet.decrypt(key));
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
                Assertions.assertEquals(REFUSED, e.getMessage());
            }
        }

        private void save(SettingsWalletForm form) throws Exception {
            setPassword(masterCopy(form), password);
            form.saveAndRefresh();

            //The open wallets write what was posted for them
            Wallet liveMaster = form.getMasterWallet();
            storage.updateWallet(liveMaster);
            for(Wallet childWallet : liveMaster.getChildWallets()) {
                storage.updateWallet(childWallet);
            }
            awaitWritten(liveMaster);

            //Every open settings page takes over a changed LitVM link, see SettingsController.walletLitVmChanged
            for(SettingsWalletForm openForm : forms) {
                masterCopy(openForm).setLitVmLink(liveMaster.getLitVmLink().copy());
            }
        }

        /** The label of this event is read on the thread that writes the file, after everything queued before it. */
        private static void awaitWritten(Wallet liveMaster) throws InterruptedException {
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

        private static Wallet masterCopy(SettingsWalletForm form) {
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
                    DeterministicSeed seed = wallet.getKeystores().getFirst().getSeed();
                    if(!opens(seed.isEncrypted(), () -> words.equals((seed.isEncrypted() ? seed.decrypt(walletAndKey.getKey()) : seed).getMnemonicCode()))) {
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

    /** Both pages are open when the password changes in the first; then something else is applied in the second. */
    private static void changeInAnotherPage(String password, String newPassword, int first, int second, Consumer<SettingsWalletForm> change,
                                            List<Function<Wallet, Wallet>> accounts) throws Exception {
        OpenWallet wallet = new OpenWallet(password, accounts);
        SettingsWalletForm firstForm = wallet.settings(first);
        SettingsWalletForm secondForm = wallet.settings(second);
        wallet.changePassword(firstForm, newPassword);
        wallet.apply(secondForm, change);
        wallet.assertOpensWithPresentPassword(accounts.size() + 1);
    }
}
