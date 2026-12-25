package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.crypto.ECKey;
import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.LitVmLink;
import com.sparrowwallet.drongo.wallet.MakerHistoryEntry;
import com.sparrowwallet.drongo.wallet.MasterPrivateExtendedKey;
import com.sparrowwallet.drongo.wallet.PendingMint;
import com.sparrowwallet.drongo.wallet.SwapEntry;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.AppServices;
import com.sparrowwallet.sparrow.EventManager;
import com.sparrowwallet.sparrow.event.*;
import com.sparrowwallet.sparrow.io.KeysCheck;
import com.sparrowwallet.sparrow.io.KeysLockedException;
import com.sparrowwallet.sparrow.io.Storage;
import com.sparrowwallet.sparrow.io.StorageException;
import com.sparrowwallet.sparrow.io.db.DbPersistence;
import javafx.beans.property.BooleanProperty;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * This class extends WalletForm to allow rollback of wallet changes. It is used exclusively by SettingsController for this purpose.
 * Note it should not be registered to listen for events - this will cause double wallet updates.
 */
public class SettingsWalletForm extends WalletForm {
    public static final String KEYS_MISMATCH = "Not saved: the wallet's keys do not match its password. Close the app and open it again.";
    public static final String SAVE_INCOMPLETE = "The change could not be saved completely. Do not change anything else. Close the app, open it again and try your old password first, " +
            "then the new one. Keep this file and all backups.";

    //Shown when this program already holds the same file open and the last guard refuses a password change (the early question in
    //SettingsController shows the first form, without the extra sentence). Title PasswordNotChangedException.TITLE.
    public static final String OPEN_ELSEWHERE_EARLY = "This wallet is still open in another place in this program, so the password was not changed. " +
            "The wallet file opens as before. Close the app, start it again, open the wallet once and then change the password.";
    public static final String OPEN_ELSEWHERE_LAST_GUARD = "This wallet is still open in another place in this program, so the password was not changed. " +
            "The wallet file opens as before. Change nothing more: it would not be saved. Close the app, start it again, open the wallet once and then change the password.";

    public static final String CHANGE_NOT_COMPLETE_TITLE = "Password change not complete";

    public static final String BACKUPS_KEPT = "Old backups were kept. They still open with your earlier password. When every account has opened with the new password, you can delete them yourself.";
    public static final String BACKUPS_WITHOUT_PASSWORD_KEPT = "Old backups were kept. They still open without a password, so anyone who gets these files can open this wallet. When every account has opened with the new password, delete them yourself.";

    private Wallet walletCopy;
    private final WalletForm appWalletForm;
    private ECKey copyPubKey;       //the key of the wallet file which the keystores in the copy are encrypted with
    private ECKey requestedPubKey;  //the key this form has last set on the storage, until the copy is saved or dropped
    private boolean saveFailed;     //whether the copy has taken the place of the open wallet without being saved for certain
    private String backupsKept;     //what to say after the save where backups were to be deleted and are not
    private boolean copyUnlocked;   //whether the keystores in the copy were decrypted to be encrypted with another key

    public SettingsWalletForm(Storage storage, Wallet currentWallet, WalletForm appWalletForm) {
        super(storage, currentWallet);
        this.walletCopy = copyWallet(currentWallet);
        this.appWalletForm = appWalletForm;
        this.copyPubKey = storage.getEncryptionPubKey();
        disposeRefreshNodes();
    }

    @Override
    public Wallet getWallet() {
        return walletCopy;
    }

    @Override
    public void setWallet(Wallet wallet) {
        //An account replaced in settings takes the place of the one in the master copy, so that changes made to the master copy's accounts reach it
        if(!wallet.isMasterWallet() && walletCopy != null && !walletCopy.isMasterWallet() && wallet.getMasterWallet() == walletCopy.getMasterWallet()) {
            List<Wallet> childWallets = wallet.getMasterWallet().getChildWallets();
            for(int i = 0; i < childWallets.size(); i++) {
                if(childWallets.get(i) == walletCopy) {
                    childWallets.set(i, wallet);
                }
            }
        }

        this.walletCopy = wallet;
    }

    //An account is copied as the child of a copy of its master wallet, rather than as a copy of its own, so that a change made to the master copy and
    //its accounts, such as encrypting them all, also applies to it
    private static Wallet copyWallet(Wallet wallet) {
        if(wallet.isMasterWallet()) {
            return wallet.copy();
        }

        Wallet masterWalletCopy = wallet.getMasterWallet().copy();
        int childIndex = wallet.getMasterWallet().getChildWallets().indexOf(wallet);
        return masterWalletCopy.getChildWallets().get(childIndex);
    }

    public WalletForm getAppWalletForm() {
        return appWalletForm;
    }

    @Override
    public boolean isLocked() {
        return appWalletForm.isLocked();
    }

    @Override
    public BooleanProperty lockedProperty() {
        return appWalletForm.lockedProperty();
    }

    @Override
    public void setLocked(boolean locked) {
        appWalletForm.setLocked(locked);
    }

    @Override
    public void revert() {
        this.walletCopy = copyWallet(super.getWallet());
        this.requestedPubKey = null;
        this.copyUnlocked = false;
    }

    /** Drops the copy for a new one, after the wallet file has been saved with another password in another settings page. */
    public void filePasswordChanged() {
        revert();
        this.copyPubKey = getStorage().getEncryptionPubKey();
    }

    /** Returns false if the wallet file has another password than the keystores in the copy, which was not set by this form. */
    public boolean isCopyCurrent() {
        ECKey storagePubKey = getStorage().getEncryptionPubKey();
        return Objects.equals(storagePubKey, copyPubKey) || (requestedPubKey != null && requestedPubKey.equals(storagePubKey));
    }

    /**
     * Decrypts the copy with the present key, to be encrypted with another one, or to be saved without. The other wallets of the file are taken as
     * they are now: other pages may have changed them since the copy was made.
     *
     * @throws PasswordNotChangedException where the password cannot be changed now
     * @throws KeysLockedException where the key is not the one of every keystore
     */
    public void unlockCopy(Key key) throws StorageException {
        checkCopyCurrent();
        renewOtherWallets();
        checkAllSaved();
        try {
            for(Wallet copy : getCopiesToEncrypt()) {
                KeysCheck.decrypt(copy, key);
            }
        } catch(KeysLockedException e) {
            revert();
            throw e;
        }

        //A copy of the link in an account may be older than the password, and stays in the file as it is. The master wallet's own is the one in use
        LitVmLink litVmLink = getMasterWalletCopy().getLitVmLink();
        if(litVmLink != null && litVmLink.isEncrypted()) {
            revert();
            throw new PasswordNotChangedException(PasswordNotChangedException.LITVM_LOCKED, true);
        }
        copyUnlocked = true;
    }

    /**
     * Encrypts the copy with the key to save it with, or with the present key where a password change is abandoned.
     *
     * @throws PasswordNotChangedException where the password cannot be changed now
     */
    public void lockCopy(Key key, ECKey encryptionPubKey) throws StorageException {
        checkCopyCurrent();
        ECKey storagePubKey = getStorage().getEncryptionPubKey();
        if(encryptionPubKey.equals(storagePubKey)) {
            renewOtherWallets();
        } else if(storagePubKey != null) {
            if(!copyUnlocked) {
                renewOtherWallets();
                checkAllSaved();
            }
            checkAllUnlocked();
        }

        getCopiesToEncrypt().forEach(copy -> copy.encrypt(key));
        copyUnlocked = false;
    }

    /** Takes a new copy of every wallet of the file except the one that is edited here. */
    private void renewOtherWallets() {
        if(requestedPubKey != null && !requestedPubKey.equals(copyPubKey)) {
            //After a password change that failed to save only the copy is encrypted with the key of the storage, and the open wallets may not be
            return;
        }

        Wallet masterWallet = getMasterWallet();
        Wallet masterWalletCopy = masterWallet.copy();
        if(walletCopy.isMasterWallet()) {
            walletCopy.setChildWallets(new ArrayList<>(masterWalletCopy.getChildWallets()));
            walletCopy.getChildWallets().forEach(childWalletCopy -> childWalletCopy.setMasterWallet(walletCopy));
            walletCopy.setLitVmLink(masterWalletCopy.getLitVmLink());
        } else {
            int index = masterWallet.getChildWallets().indexOf(wallet);
            if(index < 0) {
                masterWalletCopy.getChildWallets().add(walletCopy);
            } else {
                masterWalletCopy.getChildWallets().set(index, walletCopy);
            }
            walletCopy.setMasterWallet(masterWalletCopy);
        }
    }

    /** The other open wallets of the file which have keys to encrypt. */
    private List<Wallet> getOtherWalletsWithKeys() {
        return getMasterWallet().getAllWallets().stream().filter(other -> other != wallet && other.containsMasterPrivateKeys()).toList();
    }

    //The keys of an account which is not in the file yet are not changed there, and it would later be saved with those it has now
    private void checkAllSaved() throws StorageException {
        List<String> unsaved = getOtherWalletsWithKeys().stream().filter(other -> !getStorage().isPersisted(other)).map(Wallet::getDisplayName).toList();
        if(!unsaved.isEmpty()) {
            List<String> names = getMasterWallet().getAllWallets().stream().map(Wallet::getDisplayName).toList();
            boolean namesUnique = unsaved.stream().allMatch(name -> names.stream().filter(name::equals).count() == 1);
            throw new PasswordNotChangedException(PasswordNotChangedException.getUnsavedMessage(unsaved, namesUnique), false);
        }
    }

    //A keystore that is encrypted already is not encrypted again, and one that the copy does not have is not changed in the file
    private void checkAllUnlocked() throws StorageException {
        Wallet masterWalletCopy = getMasterWalletCopy();
        boolean encrypted = getCopiesToEncrypt().stream().anyMatch(KeysCheck::isLocked);
        if(encrypted && !copyUnlocked) {
            //A file without a password has keys which are locked with another one
            revert();
            throw new KeysLockedException(null);
        }

        LitVmLink litVmLink = masterWalletCopy.getLitVmLink();
        if(litVmLink != null && litVmLink.isEncrypted()) {
            //In a file without a password, or linked again since the copy was decrypted
            revert();
            throw new PasswordNotChangedException(PasswordNotChangedException.LITVM_LOCKED, true);
        }

        boolean sameKeys = getOtherWalletsWithKeys().stream()
                .allMatch(other -> hasSameKeys(other, other.isMasterWallet() ? masterWalletCopy : masterWalletCopy.getChildWallet(other.getName())));
        if(encrypted || !sameKeys) {
            revert();
            throw new PasswordNotChangedException(PasswordNotChangedException.ACCOUNTS_CHANGED, true);
        }
    }

    private static boolean hasSameKeys(Wallet original, Wallet copy) {
        if(copy == null || original.getKeystores().size() != copy.getKeystores().size()) {
            return false;
        }

        for(int i = 0; i < original.getKeystores().size(); i++) {
            Keystore originalKeystore = original.getKeystores().get(i);
            Keystore copyKeystore = copy.getKeystores().get(i);
            if(originalKeystore.hasSeed() != copyKeystore.hasSeed() || originalKeystore.hasMasterPrivateExtendedKey() != copyKeystore.hasMasterPrivateExtendedKey()
                    || !Objects.equals(originalKeystore.getExtendedPublicKey(), copyKeystore.getExtendedPublicKey())) {
                return false;
            }
        }

        return true;
    }

    //A wallet encrypts and decrypts its nested wallets along with itself
    private List<Wallet> getCopiesToEncrypt() {
        return getMasterWalletCopy().getAllWallets();
    }

    private Wallet getMasterWalletCopy() {
        return walletCopy.isMasterWallet() ? walletCopy : walletCopy.getMasterWallet();
    }

    /** Takes over the LitVM link of an open wallet of the file, or that it has none any more. */
    public void litVmLinkChanged(Wallet changedWallet) {
        Wallet copy = changedWallet == wallet ? walletCopy : (changedWallet.isMasterWallet() ? getMasterWalletCopy() : getMasterWalletCopy().getChildWallet(changedWallet.getName()));
        if(copy != null) {
            copy.setLitVmLink(changedWallet.getLitVmLink() == null ? null : changedWallet.getLitVmLink().copy());
        }
    }

    /**
     * Sets the key to save the wallet file with, once the keystores in the copy have been encrypted with it. Backups are only deleted where a single
     * write changes everything in the file, as they are the way back if one of several fails.
     */
    public void setEncryptionPubKey(ECKey encryptionPubKey, boolean deleteBackups) throws StorageException {
        checkCopyCurrent();
        if(copyUnlocked) {
            //The password is taken away
            checkAllUnlocked();
            copyUnlocked = false;
        }
        requestedPubKey = encryptionPubKey;
        boolean singleWrite = isSingleWrite();
        backupsKept = !deleteBackups || singleWrite || !getStorage().hasBackups() ? null : (Storage.NO_PASSWORD_KEY.equals(copyPubKey) ? BACKUPS_WITHOUT_PASSWORD_KEPT : BACKUPS_KEPT);
        getStorage().setEncryptionPubKey(encryptionPubKey, deleteBackups && singleWrite);
    }

    //The accounts which were not opened are among the child wallets too
    private boolean isSingleWrite() {
        Wallet masterWallet = getMasterWallet();
        LitVmLink litVmLink = masterWallet.getLitVmLink();
        return masterWallet.getChildWallets().isEmpty() && (litVmLink == null || !litVmLink.isSeparateAccount())
                && !saveFailed && !isRefreshNecessary(wallet, walletCopy) && !isLabelChanged(wallet, walletCopy) && Objects.equals(wallet.getWatchLast(), walletCopy.getWatchLast());
    }

    private static boolean isLabelChanged(Wallet original, Wallet changed) {
        for(int i = 0; i < original.getKeystores().size(); i++) {
            if(!Objects.equals(original.getKeystores().get(i).getLabel(), changed.getKeystores().get(i).getLabel())) {
                return true;
            }
        }

        return false;
    }

    /** What to tell the user after a save where backups were to be deleted and were kept, or null. */
    public String getBackupsKept() {
        return backupsKept;
    }

    public void showBackupsKept() {
        if(backupsKept != null) {
            AppServices.showAlertDialog("Backups Kept", backupsKept, Alert.AlertType.INFORMATION, ButtonType.OK);
            backupsKept = null;
        }
    }

    /** The title to report a failed save with. */
    public static String getSaveErrorTitle(Exception exception) {
        if(DbPersistence.FILE_OPEN_ELSEWHERE.equals(exception.getMessage())) {
            return PasswordNotChangedException.TITLE;
        }
        if(DbPersistence.PASSWORD_CHANGE_INCOMPLETE.equals(exception.getMessage())) {
            return CHANGE_NOT_COMPLETE_TITLE;
        }
        return exception instanceof PasswordNotChangedException ? PasswordNotChangedException.TITLE :
                (exception instanceof KeysLockedException ? KeysLockedException.TITLE : "Error saving wallet");
    }

    //The second text: the change had begun and failed, so which password opens the file is not known. The action comes first because
    //a narrow window may show only the first line. When a password is taken away there is no new one, so the bracket is left out, and
    //a wallet with no seed words to look at gets the shorter words.
    public static String changeNotCompleteText(boolean hasSeed, boolean passwordRemoved) {
        if(hasSeed) {
            return "Do not close the app yet, and change nothing more: it would not be saved. Look at your seed words" +
                    (passwordRemoved ? "" : " (with the new password)") +
                    " and write them down if you have not. Then close the app. It is not known which password opens this wallet file now. " +
                    "Delete nothing, keep this file, every copy of it and both passwords, and ask us.";
        }
        return "Delete nothing, and change nothing more: it would not be saved. Keep this file, every copy of it and both passwords. " +
                "It is not known which password opens this wallet file now. Close the app and ask us.";
    }

    private boolean walletHasSeed() {
        return walletHasSeed(getWallet());
    }

    private static boolean walletHasSeed(Wallet wallet) {
        return wallet != null && wallet.getKeystores().stream().anyMatch(Keystore::hasSeed);
    }

    /** The second text for a given wallet, for the save paths that have the wallet but not this form (the update thread's failure event). */
    public static String changeNotCompleteText(Wallet wallet, boolean passwordRemoved) {
        return changeNotCompleteText(walletHasSeed(wallet), passwordRemoved);
    }

    /** Whether the changes made in the copy are gone with a failed save. */
    public static boolean isCopyDropped(Exception exception) {
        return exception instanceof KeysLockedException || (exception instanceof PasswordNotChangedException notChanged && notChanged.isCopyDropped());
    }

    /** The words to report a failed save with. Where it was to change the password, it is not known how much of that has reached the file. */
    public String getSaveError(Exception exception) {
        //Refused because the file was held elsewhere: nothing was changed, the file opens as before. The check in SettingsController
        //shows the first form before the change; a refusal that reaches a save shows the second form, with the extra sentence.
        if(DbPersistence.FILE_OPEN_ELSEWHERE.equals(exception.getMessage())) {
            return OPEN_ELSEWHERE_LAST_GUARD;
        }
        //The change had begun and failed, or a change was in progress and some other error stopped it: the file's password is not known.
        if(DbPersistence.PASSWORD_CHANGE_INCOMPLETE.equals(exception.getMessage())
                || (isCopyCurrent() && requestedPubKey != null && !requestedPubKey.equals(copyPubKey))) {
            return changeNotCompleteText(walletHasSeed(), Storage.NO_PASSWORD_KEY.equals(requestedPubKey));
        }

        return exception.getMessage();
    }

    private void checkCopyCurrent() throws StorageException {
        if(!isCopyCurrent()) {
            throw new StorageException(KEYS_MISMATCH);
        }
    }

    @Override
    public void saveAndRefresh() throws IOException, StorageException {
        checkCopyCurrent();
        try {
            saveCopy();
        } catch(Throwable e) {
            //The key stays as set: the copy is encrypted with it, and may already have taken the place of the open wallet
            getStorage().keepBackups();
            saveFailed = true;
            throw e;
        }

        ECKey savedPubKey = getStorage().getEncryptionPubKey();
        boolean passwordChanged = !Objects.equals(savedPubKey, copyPubKey);
        copyPubKey = savedPubKey;
        requestedPubKey = null;
        saveFailed = false;
        if(passwordChanged) {
            EventManager.get().post(new WalletFilePasswordChangedEvent(getStorage(), this));
        }
    }

    private void saveCopy() throws IOException, StorageException {
        Wallet pastWallet = wallet.copy();

        //After a failed save the open wallet may be the same as the copy, and the file not
        if(saveFailed || isRefreshNecessary(wallet, walletCopy)) {
            boolean addressChange = isAddressChange();

            if(wallet.isValid()) {
                //Clear transaction history cache before we clear the nodes
                AppServices.clearTransactionHistoryCache(wallet);
            }

            //Clear node tree, detaching and saving any labels from the existing wallet
            walletCopy.clearNodes(wallet);

            //Retrieve master or child wallets from current active wallet before overwriting
            Wallet masterWallet = wallet.isMasterWallet() ? null : wallet.getMasterWallet();
            Integer childIndex = wallet.isMasterWallet() ? null : wallet.getMasterWallet().getChildWallets().indexOf(wallet);
            List<Wallet> childWallets = wallet.getChildWallets();
            Wallet liveWallet = wallet;

            //Replace the SettingsWalletForm wallet reference - note that this reference is only shared with the WalletForm wallet with WalletAddressesChangedEvent below
            wallet = walletCopy.copy();

            //Restore bidirectional links between original master or child wallets
            if(wallet.isMasterWallet()) {
                wallet.setChildWallets(childWallets);
                wallet.getChildWallets().forEach(childWallet -> childWallet.setMasterWallet(wallet));
            } else if(masterWallet != null && childIndex != null) {
                wallet.setMasterWallet(masterWallet);
                masterWallet.getChildWallets().set(childIndex, wallet);
            }

            //The copy was taken when Settings opened, so take swaps and pending mints from the live wallets, which kept changing since
            carryLiveState(liveWallet, wallet);
            for(Wallet childWallet : wallet.getChildWallets()) {
                childWallets.stream().filter(liveChild -> liveChild.getName().equals(childWallet.getName())).findFirst()
                        .ifPresent(liveChild -> carryLiveState(liveChild, childWallet));
            }

            save();

            EventManager.get().post(new WalletAddressesChangedEvent(wallet, addressChange ? null : pastWallet, getWalletId()));

            //A password changed along with a change needing a refresh must still reach the keystores the save above does not write
            postEncryptionChangedKeystores();
            postEncryptionChangedLitVmLink();
        } else {
            List<Keystore> labelChangedKeystores = getLabelChangedKeystores(wallet, walletCopy);
            if(!labelChangedKeystores.isEmpty()) {
                EventManager.get().post(new KeystoreLabelsChangedEvent(wallet, pastWallet, getWalletId(), labelChangedKeystores));
            }

            if(!Objects.equals(wallet.getWatchLast(), walletCopy.getWatchLast())) {
                EventManager.get().post(new WalletWatchLastChangedEvent(wallet, pastWallet, getWalletId(), walletCopy.getWatchLast()));
            }

            List<Keystore> encryptionChangedKeystores = postEncryptionChangedKeystores();

            postEncryptionChangedLitVmLink();

            if(labelChangedKeystores.isEmpty() && encryptionChangedKeystores.isEmpty()) {
                //Can only be a wallet password change on a wallet without private keys
                EventManager.get().post(new WalletPasswordChangedEvent(wallet, pastWallet, getWalletId()));
            }
        }
    }

    //A password change re-encrypts a separate LitVM account's secret along with the keystores, also the copies of it that are in accounts
    private void postEncryptionChangedLitVmLink() {
        Wallet masterWallet = getMasterWallet();
        Wallet masterWalletCopy = getMasterWalletCopy();
        postEncryptionChangedLitVmLink(masterWallet, masterWalletCopy);
        for(Wallet childWallet : masterWallet.getChildWallets()) {
            Wallet childWalletCopy = masterWalletCopy.getChildWallet(childWallet.getName());
            if(childWalletCopy != null) {
                postEncryptionChangedLitVmLink(childWallet, childWalletCopy);
            }
        }
    }

    private static void postEncryptionChangedLitVmLink(Wallet original, Wallet changed) {
        LitVmLink litVmLink = original.getLitVmLink();
        LitVmLink litVmLinkCopy = changed.getLitVmLink();
        if(litVmLink != null && litVmLinkCopy != null && !Objects.equals(litVmLink.getEncryptedData(), litVmLinkCopy.getEncryptedData())) {
            original.setLitVmLink(litVmLinkCopy.copy());
            EventManager.get().post(new WalletLitVmChangedEvent(original));
        }
    }

    private static void carryLiveState(Wallet live, Wallet target) {
        if(live == target) {
            return;
        }

        List<SwapEntry> swapEntries = live.getSwapEntries().stream().map(SwapEntry::copy).toList();
        target.getSwapEntries().clear();
        target.getSwapEntries().addAll(swapEntries);

        List<MakerHistoryEntry> makerHistory = live.getMakerHistory().stream().map(MakerHistoryEntry::copy).toList();
        target.getMakerHistory().clear();
        target.getMakerHistory().addAll(makerHistory);

        List<PendingMint> pendingMints = live.getPendingMints().stream().map(PendingMint::copy).toList();
        target.getPendingMints().clear();
        target.getPendingMints().addAll(pendingMints);
    }

    //Posts the keystores of the master wallet and its accounts whose encryption the copy changed, returning those of the master wallet
    private List<Keystore> postEncryptionChangedKeystores() {
        Wallet masterWallet = getMasterWallet();
        Wallet masterWalletCopy = walletCopy.isMasterWallet() ? walletCopy : walletCopy.getMasterWallet();
        List<Keystore> encryptionChangedKeystores = getEncryptionChangedKeystores(masterWallet, masterWalletCopy);
        if(!encryptionChangedKeystores.isEmpty()) {
            EventManager.get().post(new KeystoreEncryptionChangedEvent(masterWallet, masterWallet.copy(), getStorage().getWalletId(masterWallet), encryptionChangedKeystores));
        }

        for(Wallet childWallet : masterWallet.getChildWallets()) {
            Wallet childWalletCopy = masterWalletCopy.getChildWallet(childWallet.getName());
            if(childWalletCopy != null) {
                List<Keystore> childEncryptionChangedKeystores = getEncryptionChangedKeystores(childWallet, childWalletCopy);
                if(!childEncryptionChangedKeystores.isEmpty()) {
                    EventManager.get().post(new KeystoreEncryptionChangedEvent(childWallet, childWallet.copy(), getStorage().getWalletId(childWallet),
                            childEncryptionChangedKeystores));
                }
            }
        }

        return encryptionChangedKeystores;
    }

    //Returns true for any change, other than a keystore label change, to trigger a full wallet refresh
    //Even though this is not strictly necessary for some changes, it it better to refresh on saving so background transaction history updates on the old wallet have no effect/are not lost
    private boolean isRefreshNecessary(Wallet original, Wallet changed) {
        if(!original.isValid() || !changed.isValid()) {
            return true;
        }

        if(isAddressChange(original, changed)) {
            return true;
        }

        for(int i = 0; i < original.getKeystores().size(); i++) {
            Keystore originalKeystore = original.getKeystores().get(i);
            Keystore changedKeystore = changed.getKeystores().get(i);

            if(originalKeystore.getSource() != changedKeystore.getSource()) {
                return true;
            }

            if(originalKeystore.getWalletModel() != changedKeystore.getWalletModel()) {
                return true;
            }

            if((originalKeystore.getSeed() == null && changedKeystore.getSeed() != null) || (originalKeystore.getSeed() != null && changedKeystore.getSeed() == null)) {
                return true;
            }

            if((originalKeystore.getMasterPrivateExtendedKey() == null && changedKeystore.getMasterPrivateExtendedKey() != null) || (originalKeystore.getMasterPrivateExtendedKey() != null && changedKeystore.getMasterPrivateExtendedKey() == null)) {
                return true;
            }
        }

        if(original.getGapLimit() != changed.getGapLimit()) {
            return true;
        }

        if(!Objects.equals(original.getBirthDate(), changed.getBirthDate())) {
            return true;
        }

        return false;
    }

    protected boolean isAddressChange() {
        return isAddressChange(wallet, walletCopy);
    }

    private boolean isAddressChange(Wallet original, Wallet changed) {
        if(original.getPolicyType() != changed.getPolicyType()) {
            return true;
        }

        if(original.getScriptType() != changed.getScriptType()) {
            return true;
        }

        //TODO: Determine if Miniscript has changed for custom policies

        if(!Objects.equals(getNumSignaturesRequired(original.getDefaultPolicy()), getNumSignaturesRequired(changed.getDefaultPolicy()))) {
            return true;
        }

        if(original.getKeystores().size() != changed.getKeystores().size()) {
            return true;
        }

        for(int i = 0; i < original.getKeystores().size(); i++) {
            Keystore originalKeystore = original.getKeystores().get(i);
            Keystore changedKeystore = changed.getKeystores().get(i);

            if(!Objects.equals(originalKeystore.getKeyDerivation(), changedKeystore.getKeyDerivation())) {
                return true;
            }

            if(!Objects.equals(originalKeystore.getExtendedPublicKey(), changedKeystore.getExtendedPublicKey())) {
                return true;
            }

            if(!Objects.equals(originalKeystore.getSilentPaymentScanAddress(), changedKeystore.getSilentPaymentScanAddress())) {
                return true;
            }
        }

        return false;
    }

    private Integer getNumSignaturesRequired(Policy policy) {
        return policy == null ? null : policy.getNumSignaturesRequired();
    }

    private List<Keystore> getLabelChangedKeystores(Wallet original, Wallet changed) {
        List<Keystore> changedKeystores = new ArrayList<>();
        for(int i = 0; i < original.getKeystores().size(); i++) {
            Keystore originalKeystore = original.getKeystores().get(i);
            Keystore changedKeystore = changed.getKeystores().get(i);

            if(!Objects.equals(originalKeystore.getLabel(), changedKeystore.getLabel())) {
                originalKeystore.setLabel(changedKeystore.getLabel());
                changedKeystores.add(originalKeystore);
            }
        }

        return changedKeystores;
    }

    private List<Keystore> getEncryptionChangedKeystores(Wallet original, Wallet changed) {
        List<Keystore> changedKeystores = new ArrayList<>();
        //A wallet whose keystores were replaced may have a different number of them
        for(int i = 0; i < Math.min(original.getKeystores().size(), changed.getKeystores().size()); i++) {
            Keystore originalKeystore = original.getKeystores().get(i);
            Keystore changedKeystore = changed.getKeystores().get(i);

            if(originalKeystore.hasSeed() && changedKeystore.hasSeed()) {
                if(!Objects.equals(originalKeystore.getSeed().getEncryptedData(), changedKeystore.getSeed().getEncryptedData())) {
                    DeterministicSeed changedSeed = changedKeystore.getSeed().copy();
                    changedSeed.setId(originalKeystore.getSeed().getId());
                    originalKeystore.setSeed(changedSeed);
                    changedKeystores.add(originalKeystore);
                }
            }

            if(originalKeystore.hasMasterPrivateExtendedKey() && changedKeystore.hasMasterPrivateExtendedKey()) {
                if(!Objects.equals(originalKeystore.getMasterPrivateExtendedKey().getEncryptedData(), changedKeystore.getMasterPrivateExtendedKey().getEncryptedData())) {
                    MasterPrivateExtendedKey changedMpek = changedKeystore.getMasterPrivateExtendedKey().copy();
                    changedMpek.setId(originalKeystore.getMasterPrivateExtendedKey().getId());
                    originalKeystore.setMasterPrivateExtendedKey(changedMpek);
                    changedKeystores.add(originalKeystore);
                }
            }
        }

        return changedKeystores;
    }

    public void childWalletSaved(Wallet childWallet) {
        //Update the child wallets for the master wallet of the local walletCopy to ensure all KeystoreEncryptionChangedEvents are posted
        Wallet masterWalletCopy = walletCopy.isMasterWallet() ? walletCopy : walletCopy.getMasterWallet();
        Wallet childWalletCopy = masterWalletCopy.getChildWallet(childWallet.getName());
        if(childWalletCopy == null) {
            childWalletCopy = childWallet.copy();
            childWalletCopy.setMasterWallet(masterWalletCopy);
            masterWalletCopy.getChildWallets().add(childWalletCopy);
        }
    }

    public void gapLimitChanged(int gapLimit) {
        walletCopy.setGapLimit(gapLimit);
    }
}
