package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.crypto.ECKey;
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
import com.sparrowwallet.sparrow.io.Storage;
import com.sparrowwallet.sparrow.io.StorageException;
import javafx.beans.property.BooleanProperty;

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

    private Wallet walletCopy;
    private final WalletForm appWalletForm;
    private ECKey copyPubKey;       //the key of the wallet file which the keystores in the copy are encrypted with
    private ECKey requestedPubKey;  //the key this form has last set on the storage, until the copy is saved or dropped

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

    /** Sets the key to save the wallet file with, once the keystores in the copy have been encrypted with it. */
    public void setEncryptionPubKey(ECKey encryptionPubKey, boolean deleteBackups) throws StorageException {
        checkCopyCurrent();
        requestedPubKey = encryptionPubKey;
        getStorage().setEncryptionPubKey(encryptionPubKey, deleteBackups);
    }

    /** The words to report a failed save with. Where it was to change the password, it is not known how much of that has reached the file. */
    public String getSaveError(Exception exception) {
        if(isCopyCurrent() && requestedPubKey != null && !requestedPubKey.equals(copyPubKey)) {
            return SAVE_INCOMPLETE;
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
            throw e;
        }

        ECKey savedPubKey = getStorage().getEncryptionPubKey();
        boolean passwordChanged = !Objects.equals(savedPubKey, copyPubKey);
        copyPubKey = savedPubKey;
        requestedPubKey = null;
        if(passwordChanged) {
            EventManager.get().post(new WalletFilePasswordChangedEvent(getStorage(), this));
        }
    }

    private void saveCopy() throws IOException, StorageException {
        Wallet pastWallet = wallet.copy();

        if(isRefreshNecessary(wallet, walletCopy)) {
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

    //A password change re-encrypts a separate LitVM account's secret along with the keystores
    private void postEncryptionChangedLitVmLink() {
        Wallet masterWallet = getMasterWallet();
        Wallet masterWalletCopy = walletCopy.isMasterWallet() ? walletCopy : walletCopy.getMasterWallet();
        LitVmLink litVmLink = masterWallet.getLitVmLink();
        LitVmLink litVmLinkCopy = masterWalletCopy.getLitVmLink();
        if(litVmLink != null && litVmLinkCopy != null && !Objects.equals(litVmLink.getEncryptedData(), litVmLinkCopy.getEncryptedData())) {
            masterWallet.setLitVmLink(litVmLinkCopy.copy());
            EventManager.get().post(new WalletLitVmChangedEvent(masterWallet));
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
