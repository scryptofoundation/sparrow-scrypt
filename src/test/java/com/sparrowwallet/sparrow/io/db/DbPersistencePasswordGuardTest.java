package com.sparrowwallet.sparrow.io.db;

import com.sparrowwallet.drongo.ExtendedKey;
import com.sparrowwallet.drongo.KeyDerivation;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.crypto.ECKey;
import com.sparrowwallet.drongo.crypto.EncryptionType;
import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.KeystoreSource;
import com.sparrowwallet.drongo.wallet.PendingMint;
import com.sparrowwallet.drongo.wallet.StandardAccount;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.drongo.wallet.WalletModel;
import com.sparrowwallet.sparrow.io.PersistenceType;
import com.sparrowwallet.sparrow.io.Storage;
import com.sparrowwallet.sparrow.io.StorageException;
import com.sparrowwallet.sparrow.io.WalletAndKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * One connection for each file: a password change replaces the file and is refused while another connection holds it. Through the
 * public question Storage.isWalletFileOpenElsewhere and the marker DbPersistence.FILE_OPEN_ELSEWHERE. The tests that check the present
 * password still opens everything use wallets with real seeds, so each account's seed is verified, not only a public key.
 */
public class DbPersistencePasswordGuardTest {
    private static final String TEST_XPUB = "xpub6BrhGFTWPd3DXo8s2BPxHHzCmBCyj8QvamcEUaq8EDwnwXpvvcU9LzpJqENHcqHkqwTn2vPhynGVoEqj3PAB3NxnYZrvCsSfoCniJKaggdy";

    private Path tempDir;

    @BeforeEach
    public void setUp() throws Exception {
        tempDir = Files.createTempDirectory("sprw-guard");
    }

    @AfterEach
    public void tearDown() throws Exception {
        if(tempDir != null) {
            try(Stream<Path> paths = Files.walk(tempDir)) {
                paths.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
            }
        }
    }

    @Test
    public void theEarlyQuestionIsTrueOnlyWhileTheFileIsHeldMoreThanOnce() throws Exception {
        File walletFile = createWallet("Savings", null);

        Storage first = open(walletFile, null);
        try {
            Assertions.assertFalse(first.isWalletFileOpenElsewhere(), "one connection must not count as open elsewhere");

            Storage second = open(walletFile, null);
            try {
                Assertions.assertTrue(first.isWalletFileOpenElsewhere(), "a second connection must be seen");
                Assertions.assertTrue(second.isWalletFileOpenElsewhere(), "from either side");
            } finally {
                second.closeAndWait();
            }

            Assertions.assertFalse(first.isWalletFileOpenElsewhere(), "closing the second connection must clear it");
        } finally {
            first.closeAndWait();
        }
    }

    @Test
    public void aChangeIsRefusedWhileTheFileIsHeldTwiceAndThePresentPasswordStillOpensEverySeed() throws Exception {
        File walletFile = createSeededWallet("Savings", "pass");

        Storage first = open(walletFile, "pass");
        Storage second = open(walletFile, "pass");
        try {
            StorageException thrown = Assertions.assertThrows(StorageException.class, () -> {
                first.setEncryptionPubKey(deriveKey(first, "newpass"));
                first.saveWallet(buildWallet("Savings"));
            });
            Assertions.assertEquals(DbPersistence.FILE_OPEN_ELSEWHERE, thrown.getMessage(), "the refusal must be the file-open-elsewhere marker");
        } finally {
            first.closeAndWait();
            second.closeAndWait();
        }

        Assertions.assertTrue(Storage.isEncrypted(walletFile), "the file must still be encrypted with the old password");
        Assertions.assertTrue(opensWithAllSeeds(walletFile, "pass", 2), "the old password must still open the file and every seed in it");
        Assertions.assertFalse(opensWithAllSeeds(walletFile, "newpass", 2), "the new password must not open the file and its seeds");
    }

    @Test
    public void aChangeIsRefusedWithNoPasswordOnTheFileHeldTwiceAndEverySeedStaysReadable() throws Exception {
        //An unencrypted file CAN be held twice on every platform (no header is read under a lock), so this proves the last wall without a password.
        File walletFile = createSeededWallet("Savings", null);

        Storage first = open(walletFile, null);
        //Derive the new key before the second opening: an encrypted header cannot be read while the file is held, so do not rely on reading it later.
        ECKey newKey = deriveKey(first, "newpass");
        Storage second = open(walletFile, null);
        try {
            StorageException thrown = Assertions.assertThrows(StorageException.class, () -> {
                first.setEncryptionPubKey(newKey);
                first.saveWallet(buildWallet("Savings"));
            });
            Assertions.assertEquals(DbPersistence.FILE_OPEN_ELSEWHERE, thrown.getMessage(), "the refusal must be the file-open-elsewhere marker");
        } finally {
            first.closeAndWait();
            second.closeAndWait();
        }

        Assertions.assertFalse(Storage.isEncrypted(walletFile), "the file must still have no password");
        Assertions.assertTrue(opensWithAllSeeds(walletFile, null, 2), "the file must still open with no password and every seed in it");
        Assertions.assertFalse(opensWithAllSeeds(walletFile, "newpass", 2), "the new password must not open the file");
    }

    @Test
    public void aChangeIsRefusedWhileTheSameFileIsHeldThroughASymbolicLinkAndEverySeedStillOpens() throws Exception {
        File walletFile = createSeededWallet("Savings", "pass");

        //A second path to the same file, resolved by its real path. Where a link cannot be made (for example Windows without the
        //privilege) the test is skipped, and runs on a platform that allows links.
        Path link = tempDir.resolve("SavingsLink." + PersistenceType.DB.getExtension());
        try {
            Files.createSymbolicLink(link, walletFile.toPath());
        } catch(Exception e) {
            Assumptions.abort("symbolic links cannot be made here (" + e.getClass().getSimpleName() + ")");
        }

        Storage first = open(walletFile, "pass");
        Storage second;
        try {
            second = open(link.toFile(), "pass");
        } catch(Exception e) {
            //This platform does not open the same file twice through a link
            first.closeAndWait();
            Assumptions.abort("the same file cannot be held open twice through a link here (" + e.getClass().getSimpleName() + ")");
            return;
        }
        try {
            StorageException thrown = Assertions.assertThrows(StorageException.class, () -> {
                first.setEncryptionPubKey(deriveKey(first, "newpass"));
                first.saveWallet(buildWallet("Savings"));
            });
            Assertions.assertEquals(DbPersistence.FILE_OPEN_ELSEWHERE, thrown.getMessage(), "the file held through a link must be seen as the same file");
        } finally {
            first.closeAndWait();
            second.closeAndWait();
        }

        Assertions.assertTrue(opensWithAllSeeds(walletFile, "pass", 2), "the present password must still open the file and every seed in it");
        Assertions.assertFalse(opensWithAllSeeds(walletFile, "newpass", 2), "the new password must not open the file and its seeds");
    }

    @Test
    public void aHundredOrdinaryChangesWithTheFileOpenOnceAreNeverRefused() throws Exception {
        //The accounts carry their own public key (seeded then seed stripped), so they are valid with nothing secret to go stale across the changes
        File walletFile = createAccountsWallet("Savings", "a");

        //Ground truth before any change: the file opens and every account is valid, with its own public key
        Assertions.assertTrue(opensWithAllAccounts(walletFile, "a", 2), "the file and every account must be valid before any change");
        List<String> keysBefore = accountKeys(walletFile, "a");

        Storage storage = new Storage(PersistenceType.DB, walletFile);
        Wallet master = storage.loadEncryptedWallet("a").getWallet();
        //Derived once; the slow step is the key derivation, not the re-encryption, so a hundred re-encryptions run quickly
        ECKey keyA = deriveKey(storage, "a");
        ECKey keyB = deriveKey(storage, "b");
        try {
            for(int i = 0; i < 100; i++) {
                Assertions.assertFalse(storage.isWalletFileOpenElsewhere(), "a file open once must never be seen as open elsewhere, change " + i);
                storage.setEncryptionPubKey(i % 2 == 0 ? keyB : keyA);
                storage.saveWallet(master);
            }
        } finally {
            storage.closeAndWait();
        }

        //The last of the hundred (i = 99, odd) set key A, so the file opens with "a" and no longer with "b"
        Assertions.assertTrue(opensWithAllAccounts(walletFile, "a", 2), "the file and every account must still open with the last password set");
        Assertions.assertFalse(opensWithAllAccounts(walletFile, "b", 2), "the other password must no longer open the file");
        Assertions.assertEquals(keysBefore, accountKeys(walletFile, "a"), "every account must keep its own public key through the hundred changes");
    }

    @Test
    public void aConnectionThatFailedToOpenDoesNotCount() throws Exception {
        File walletFile = createWallet("Savings", "pass");

        Storage first = open(walletFile, "pass");
        try {
            Storage failed = new Storage(PersistenceType.DB, walletFile);
            Assertions.assertThrows(Exception.class, () -> failed.loadEncryptedWallet("wrong"), "a wrong password must not open the file");

            Assertions.assertFalse(first.isWalletFileOpenElsewhere(), "a connection that never opened must not count");
        } finally {
            first.closeAndWait();
        }
    }

    @Test
    public void aChangeGoesThroughWholeOnceTheOtherConnectionHasClosed() throws Exception {
        //Real seeds in the master and both accounts, so "whole" means every seed is re-locked under the new password and none is left under the old
        File walletFile = createSeededWallet("Savings", "pass");

        Storage first = new Storage(PersistenceType.DB, walletFile);
        Wallet master = first.loadEncryptedWallet("pass").getWallet();
        Storage second = open(walletFile, "pass");
        try {
            //The early question refuses while the file is held twice; nothing is changed, so no save is attempted and the flag stays clear
            Assertions.assertTrue(first.isWalletFileOpenElsewhere(), "the change must be refused while the file is held twice");

            second.closeAndWait();

            //Held once again: the change is allowed and must reach every account. Re-lock every seed under the new password, as a real change does.
            Assertions.assertFalse(first.isWalletFileOpenElsewhere(), "closing the other connection must allow the change");
            Key oldKey = fileKey(first, "pass");
            Key newKey = fileKey(first, "newpass");
            master.decrypt(oldKey);
            master.encrypt(newKey);
            for(Wallet child : master.getChildWallets()) {
                child.decrypt(oldKey);
                child.encrypt(newKey);
            }
            first.setEncryptionPubKey(ECKey.fromPublicOnly(first.getEncryptionKey("newpass")));
            first.saveWallet(master);
            for(Wallet child : master.getChildWallets()) {
                first.saveWallet(child);
            }
        } finally {
            first.closeAndWait();
        }

        Assertions.assertTrue(opensWithAllSeeds(walletFile, "newpass", 2), "the new password must open the file and every seed once the other connection has closed");
        Assertions.assertFalse(opensWithAllSeeds(walletFile, "pass", 2), "the old password must no longer open the file or any seed");
    }

    @Test
    public void afterARefusalALaterSaveIsAlsoRefusedSoEverySeedStaysUnderThePresentPassword() throws Exception {
        File walletFile = createSeededWallet("Savings", "pass");

        Storage first = new Storage(PersistenceType.DB, walletFile);
        Wallet firstWallet = first.loadEncryptedWallet("pass").getWallet();
        Storage second = open(walletFile, "pass");
        try {
            //The change is refused while the file is held twice; the storage key is left at the new password
            Assertions.assertThrows(StorageException.class, () -> {
                first.setEncryptionPubKey(deriveKey(first, "newpass"));
                first.saveWallet(buildWallet("Savings"));
            });

            //The other connection closes, then a later save of one account is queued with the new storage key. Once a change has been
            //refused, every later save of this file is refused too, so the change reaches every account together or none.
            second.closeAndWait();
            first.updateWallet(firstWallet);
        } finally {
            first.closeAndWait();
        }

        Assertions.assertTrue(opensWithAllSeeds(walletFile, "pass", 2), "the old password must still open the file and EVERY seed");
        Assertions.assertFalse(opensWithAllSeeds(walletFile, "newpass", 2), "no seed may have moved to the new password");
    }

    @Test
    public void afterARefusalPendingMintsAreStillWritten() throws Exception {
        File walletFile = createWallet("Savings", "pass");

        Storage first = new Storage(PersistenceType.DB, walletFile);
        Wallet firstWallet = first.loadEncryptedWallet("pass").getWallet();
        Storage second = open(walletFile, "pass");
        try {
            Assertions.assertThrows(StorageException.class, () -> {
                first.setEncryptionPubKey(deriveKey(first, "newpass"));
                first.saveWallet(buildWallet("Savings"));
            });
            second.closeAndWait();

            //Pending mints write no keys and go to the file that stays valid, so the refusal must not block them
            firstWallet.getPendingMints().add(new PendingMint(PendingMint.Kind.INSCRIPTION, "m/0/3",
                    Sha256Hash.hash(new byte[] {1, 2, 3}), Sha256Hash.of(new byte[] {9}), 0, 10_330L, "image/png", null));
            first.savePendingMints(firstWallet);
        } finally {
            first.closeAndWait();
        }

        Storage reopened = new Storage(PersistenceType.DB, walletFile);
        try {
            Assertions.assertEquals(1, reopened.loadEncryptedWallet("pass").getWallet().getPendingMints().size(), "the pending mint must have been written under the old password");
        } finally {
            reopened.closeAndWait();
        }
    }

    private Storage open(File walletFile, CharSequence password) throws Exception {
        Storage storage = new Storage(PersistenceType.DB, walletFile);
        try {
            if(password == null) {
                storage.loadUnencryptedWallet();
            } else {
                storage.loadEncryptedWallet(password);
            }
        } catch(IOException e) {
            if(fileHeldOpenElsewhere(e)) {
                storage.closeAndWait();
                Assumptions.abort("This platform does not hold the same encrypted wallet file open twice");
            }
            throw e;
        }
        return storage;
    }

    /** Only on Windows, and only for the lock that stops a second open of the same encrypted file: that scenario is a Linux one. */
    private static boolean fileHeldOpenElsewhere(IOException e) {
        return System.getProperty("os.name", "").toLowerCase().contains("win")
                && e.getMessage() != null
                && e.getMessage().contains("another process has locked a portion of the file");
    }

    private ECKey deriveKey(Storage storage, CharSequence password) throws Exception {
        return ECKey.fromPublicOnly(storage.getEncryptionKey(password));
    }

    private boolean opensWithAllAccounts(File walletFile, CharSequence password, int expectedAccounts) {
        Storage storage = new Storage(PersistenceType.DB, walletFile);
        try {
            Wallet wallet = (password == null ? storage.loadUnencryptedWallet() : storage.loadEncryptedWallet(password)).getWallet();
            return wallet.isValid() && wallet.getChildWallets().size() == expectedAccounts && wallet.getChildWallets().stream().allMatch(Wallet::isValid);
        } catch(Exception e) {
            return false;
        } finally {
            storage.closeAndWait();
        }
    }

    @Test
    public void aNewWalletFileIsKnownByItsFullName() throws Exception {
        //A new wallet is named without the extension until it is first stored. The live-pool key must still be the full name, so a second
        //connection opening the stored file is seen from both sides and a first password is refused while the first connection is open.
        Storage first = new Storage(PersistenceType.DB, tempDir.resolve("Savings").toFile());
        first.setEncryptionPubKey(Storage.NO_PASSWORD_KEY);
        Wallet master = buildSeededWallet("Savings");
        master.addChildWallet(StandardAccount.ACCOUNT_1);
        master.addChildWallet(StandardAccount.ACCOUNT_2);
        first.saveWallet(master);
        for(Wallet child : master.getChildWallets()) {
            first.saveWallet(child);
        }
        File walletFile = first.getWalletFile();
        try {
            Storage second = new Storage(PersistenceType.DB, walletFile);
            second.loadUnencryptedWallet();
            try {
                Assertions.assertTrue(first.isWalletFileOpenElsewhere(), "the first connection must see the second");
                Assertions.assertTrue(second.isWalletFileOpenElsewhere(), "the second connection must see the first");

                StorageException thrown = Assertions.assertThrows(StorageException.class, () -> {
                    second.setEncryptionPubKey(ECKey.fromPublicOnly(second.getEncryptionKey("newpass")));
                    second.saveWallet(buildWallet("Savings"));
                });
                Assertions.assertEquals(DbPersistence.FILE_OPEN_ELSEWHERE, thrown.getMessage(), "a first password must be refused while the file is held elsewhere");
            } finally {
                second.closeAndWait();
            }
        } finally {
            first.closeAndWait();
        }

        Assertions.assertFalse(Storage.isEncrypted(walletFile), "the file must still carry no password");
        Assertions.assertTrue(opensWithAllSeeds(walletFile, null, 2), "the file must still open with no password and every seed");
    }

    /** Opens the file with the password and checks the master wallet and every account hold the one known seed, decrypted with that password. */
    private boolean opensWithAllSeeds(File walletFile, CharSequence password, int expectedAccounts) {
        Storage storage = new Storage(PersistenceType.DB, walletFile);
        try {
            WalletAndKey walletAndKey = password == null ? storage.loadUnencryptedWallet() : storage.loadEncryptedWallet(password);
            Wallet master = walletAndKey.getWallet();
            if(master.getChildWallets().size() != expectedAccounts) {
                return false;
            }
            List<Wallet> wallets = new ArrayList<>(List.of(master));
            wallets.addAll(master.getChildWallets());
            String expected = seedWords();
            for(Wallet wallet : wallets) {
                Keystore keystore = wallet.getKeystores().getFirst();
                if(password != null && !keystore.isEncrypted()) {
                    //A seed left unencrypted while the file carries a password is exactly the divergence this guards against
                    return false;
                }
                if(keystore.isEncrypted()) {
                    keystore.decrypt(walletAndKey.getKey());
                }
                if(!keystore.hasSeed() || !expected.equals(String.join(" ", keystore.getSeed().getMnemonicCode()))) {
                    return false;
                }
            }
            return true;
        } catch(Exception e) {
            return false;
        } finally {
            storage.closeAndWait();
        }
    }

    private File createWallet(String walletName, CharSequence password) throws Exception {
        Storage storage = new Storage(PersistenceType.DB, tempDir.resolve(walletName + "." + PersistenceType.DB.getExtension()).toFile());
        storage.setEncryptionPubKey(password == null ? Storage.NO_PASSWORD_KEY : ECKey.fromPublicOnly(storage.getEncryptionKey(password)));
        Wallet wallet = buildWallet(walletName);
        storage.saveWallet(wallet);
        storage.saveWallet(wallet.addChildWallet(StandardAccount.ACCOUNT_1));
        storage.saveWallet(wallet.addChildWallet(StandardAccount.ACCOUNT_2));
        storage.closeAndWait();
        return storage.getWalletFile();
    }

    /** A wallet file whose master and accounts carry their own public key but no seed: valid watch-only accounts, with nothing secret to go stale across changes. */
    private File createAccountsWallet(String walletName, CharSequence password) throws Exception {
        Storage storage = new Storage(PersistenceType.DB, tempDir.resolve(walletName + "." + PersistenceType.DB.getExtension()).toFile());
        storage.setEncryptionPubKey(password == null ? Storage.NO_PASSWORD_KEY : ECKey.fromPublicOnly(storage.getEncryptionKey(password)));
        Wallet wallet = buildSeededWallet(walletName);
        wallet.addChildWallet(StandardAccount.ACCOUNT_1);
        wallet.addChildWallet(StandardAccount.ACCOUNT_2);
        stripSeeds(wallet);
        storage.saveWallet(wallet);
        for(Wallet child : wallet.getChildWallets()) {
            storage.saveWallet(child);
        }
        storage.closeAndWait();
        return storage.getWalletFile();
    }

    /** Drops the seed from every keystore of the master and its accounts, keeping the public key, so each stays a valid watch-only keystore. */
    private static void stripSeeds(Wallet wallet) {
        List<Wallet> wallets = new ArrayList<>(List.of(wallet));
        wallets.addAll(wallet.getChildWallets());
        for(Wallet w : wallets) {
            for(Keystore keystore : w.getKeystores()) {
                keystore.setSeed(null);
                keystore.setSource(KeystoreSource.SW_WATCH);
            }
        }
    }

    /** The public key of the master and each account, in order, read back from the file: the keys the changes must not alter. */
    private List<String> accountKeys(File walletFile, CharSequence password) throws Exception {
        Storage storage = new Storage(PersistenceType.DB, walletFile);
        try {
            Wallet master = (password == null ? storage.loadUnencryptedWallet() : storage.loadEncryptedWallet(password)).getWallet();
            List<Wallet> wallets = new ArrayList<>(List.of(master));
            wallets.addAll(master.getChildWallets());
            List<String> keys = new ArrayList<>();
            for(Wallet w : wallets) {
                keys.add(w.getKeystores().getFirst().getExtendedPublicKey().toString());
            }
            return keys;
        } finally {
            storage.closeAndWait();
        }
    }

    /** A wallet file whose master and accounts carry a real seed, encrypted with the file's password, so each account's seed can be verified. */
    private File createSeededWallet(String walletName, CharSequence password) throws Exception {
        Storage storage = new Storage(PersistenceType.DB, tempDir.resolve(walletName + "." + PersistenceType.DB.getExtension()).toFile());
        storage.setEncryptionPubKey(password == null ? Storage.NO_PASSWORD_KEY : ECKey.fromPublicOnly(storage.getEncryptionKey(password)));

        Wallet wallet = buildSeededWallet(walletName);
        wallet.addChildWallet(StandardAccount.ACCOUNT_1);
        wallet.addChildWallet(StandardAccount.ACCOUNT_2);
        if(password != null) {
            Key key = fileKey(storage, password);
            wallet.encrypt(key);
            wallet.getChildWallets().forEach(child -> child.encrypt(key));
        }
        storage.saveWallet(wallet);
        for(Wallet child : wallet.getChildWallets()) {
            storage.saveWallet(child);
        }
        storage.closeAndWait();
        return storage.getWalletFile();
    }

    private Key fileKey(Storage storage, CharSequence password) throws Exception {
        ECKey fullKey = storage.getEncryptionKey(password);
        return new Key(fullKey.getPrivKeyBytes(), storage.getKeyDeriver().getSalt(), EncryptionType.Deriver.ARGON2);
    }

    private static DeterministicSeed seed() throws Exception {
        return new DeterministicSeed(Utils.hexToBytes(String.format("%032x", 3)), "", 0);
    }

    private static String seedWords() {
        try {
            return String.join(" ", seed().getMnemonicCode());
        } catch(Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Wallet buildSeededWallet(String walletName) throws Exception {
        Wallet wallet = new Wallet(walletName);
        wallet.setPolicyType(PolicyType.SINGLE_HD);
        wallet.setScriptType(ScriptType.P2WPKH);
        wallet.getKeystores().add(Keystore.fromSeed(seed(), PolicyType.SINGLE_HD, ScriptType.P2WPKH.getDefaultDerivation()));
        wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, ScriptType.P2WPKH, wallet.getKeystores(), null));
        return wallet;
    }

    private Wallet buildWallet(String walletName) {
        Wallet wallet = new Wallet(walletName);
        wallet.setPolicyType(PolicyType.SINGLE_HD);
        wallet.setScriptType(ScriptType.P2WPKH);

        Keystore keystore = new Keystore("Keystore 1");
        keystore.setSource(KeystoreSource.SW_WATCH);
        keystore.setWalletModel(WalletModel.SPARROW);
        keystore.setKeyDerivation(new KeyDerivation("60bcd3a7", "m/84'/0'/3'"));
        keystore.setExtendedPublicKey(ExtendedKey.fromDescriptor(TEST_XPUB));
        wallet.getKeystores().add(keystore);
        wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, ScriptType.P2WPKH, wallet.getKeystores(), null));

        return wallet;
    }
}
