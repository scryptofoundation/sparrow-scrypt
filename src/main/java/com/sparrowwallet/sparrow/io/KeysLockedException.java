package com.sparrowwallet.sparrow.io;

import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.Wallet;

import java.util.List;
import java.util.stream.Collectors;

/** Thrown where a password opens the wallet file but not the keys in it. */
public class KeysLockedException extends StorageException {
    public static final String TITLE = "Keys Locked";
    public static final String MESSAGE = "This password opens the wallet but not its keys. They may still be locked with your previous password. " +
            "Keep this file and all backups, and change nothing in Settings. " +
            "Until this is solved, do not receive more coins with this wallet: you may not be able to send them.";

    public KeysLockedException(Throwable cause) {
        super(MESSAGE, cause);
    }

    public KeysLockedException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The words where a wallet file is not imported, as the keys of this wallet in it are locked. */
    public static String getNotImportedMessage(Wallet wallet) {
        boolean only = wallet.isMasterWallet() && wallet.getChildWallets().stream().allMatch(Wallet::isNested);
        return "The password is right for this file, but not for " + (only ? "all of its keys" : "the keys of " + wallet.getDisplayName()) + ". Some may still be locked with an earlier password. " +
                "Nothing was imported and the file was not changed. Keep this file and every password you have used for it.";
    }

    /** The words where a wallet file is not opened, as the keys of its first wallet are locked. */
    public static String getNotOpenedMessage(String fileName, Wallet masterWallet) {
        String name = masterWallet.getChildWallets().stream().allMatch(Wallet::isNested) ? fileName : masterWallet.getDisplayName();
        return "The password is right for the wallet file " + fileName + ", but not for the keys of " + name + ". They may still be locked with an earlier password. " +
                "The wallet was not opened and nothing was changed.\n\n" +
                "This does not mean that your coins are gone. Keep this file, all its backups and every password you have used for it. " +
                "Do not delete the file, do not save another wallet under its name, and do not send more coins to it until this is solved.";
    }

    /** The words where a wallet file is opened without the accounts whose keys are locked. */
    public static String getMissingMessage(Wallet masterWallet, List<Wallet> missing) {
        String names = missing.stream().map(Wallet::getDisplayName).collect(Collectors.joining(", "));
        boolean one = missing.size() == 1;
        String message = (one ? "The account " + names + " could not be opened and is missing from the list. " : "The accounts " + names + " could not be opened and are missing from the list. ") +
                "The password is right for the wallet file, but not for the keys of " + (one ? "this account" : "these accounts") + ". They may still be locked with an earlier password.\n\n" +
                "This does not mean that " + (one ? "its" : "their") + " coins are gone. Do not send more coins to " + (one ? "it" : "them") + ". Your other accounts can be used. " +
                "Do not change the password or anything else in Settings, and do not add an account. " +
                "Keep the file, all its backups and every password you have used for it.";
        if(masterWallet.getKeystores().stream().anyMatch(Keystore::hasSeed)) {
            message += "\n\nIf you have not written down your seed words, do it now: Settings of the first account shows them.";
        }

        return message;
    }

    /** The title to show a failure to unlock a wallet's keys with. */
    public static String getTitle(Throwable exception) {
        return exception instanceof KeysLockedException ? TITLE : "Incorrect Password";
    }
}
