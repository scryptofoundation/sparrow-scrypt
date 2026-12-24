package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.sparrow.io.Storage;
import com.sparrowwallet.sparrow.wallet.SettingsWalletForm;

/**
 * Posted once a settings page has saved its wallet file with another password. The other open settings pages of the file then renew their copies
 * of its wallets.
 */
public class WalletFilePasswordChangedEvent {
    private final Storage storage;
    private final SettingsWalletForm settingsWalletForm;

    public WalletFilePasswordChangedEvent(Storage storage, SettingsWalletForm settingsWalletForm) {
        this.storage = storage;
        this.settingsWalletForm = settingsWalletForm;
    }

    /** Returns true if the password was changed in another settings page of the same wallet file. */
    public boolean concerns(SettingsWalletForm otherSettingsWalletForm) {
        return otherSettingsWalletForm != settingsWalletForm && otherSettingsWalletForm.getStorage() == storage;
    }
}
