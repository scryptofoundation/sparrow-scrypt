package com.sparrowwallet.sparrow.io;

import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.Wallet;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Thrown where a password opens the wallet file but not the keys in it. */
public class KeysLockedException extends StorageException {
    public static final String TITLE = "Keys Locked";
    public static final String MESSAGE = "This password opens the wallet but not its keys. They may still be locked with your previous password. " +
            "Keep this file and all backups, and change nothing in Settings. " +
            "Until this is solved, do not receive more coins with this wallet: you may not be able to send them.";

    private static final String NOT_REAL_KEYS_ADVICE = "Do not receive coins there. If you already have, those coins may still be reachable: " +
            "keep this wallet file, your present password, all earlier ones and the app version you used before. " +
            "Do not change the password in any version, do not delete anything, and ask us before you do anything else. " +
            "Never give your passwords or seed words to anyone.";

    private final boolean seemsToFit;

    public KeysLockedException(Throwable cause) {
        this(false, cause);
    }

    /** @param seemsToFit whether decrypting did not fail, but what came out are not keys */
    public KeysLockedException(boolean seemsToFit, Throwable cause) {
        super(MESSAGE, cause);
        this.seemsToFit = seemsToFit;
    }

    /** The same with other words. */
    public KeysLockedException(String message, KeysLockedException exception) {
        super(message, exception.getCause());
        this.seemsToFit = exception.seemsToFit;
    }

    /** Whether decrypting did not fail, but what came out are not keys. An earlier version may have shown addresses made from it. */
    public boolean seemsToFit() {
        return seemsToFit;
    }

    /** The words where a wallet file is not imported, as the keys of this wallet in it are locked. */
    public static String getNotImportedMessage(Wallet wallet) {
        boolean only = wallet.isMasterWallet() && wallet.getChildWallets().stream().allMatch(Wallet::isNested);
        return "The password is right for this file, but not for " + (only ? "all of its keys" : "the keys of " + wallet.getDisplayName()) + ". Some may still be locked with an earlier password. " +
                "Nothing was imported and the file was not changed. Keep this file and every password you have used for it.";
    }

    /** The words where a wallet file is not opened, as the keys of its first wallet are locked. */
    public static String getNotOpenedMessage(String fileName, Wallet masterWallet, KeysLockedException exception) {
        if(exception.seemsToFit()) {
            return "The wallet " + fileName + " was not opened. " + getNotRealKeysMessage(true);
        }

        String name = masterWallet.getChildWallets().stream().allMatch(Wallet::isNested) ? fileName : masterWallet.getDisplayName();
        return "The password is right for the wallet file " + fileName + ", but not for the keys of " + name + ". They may still be locked with an earlier password. " +
                "The wallet was not opened and nothing was changed.\n\n" +
                "This does not mean that your coins are gone. Keep this file, all its backups and every password you have used for it. " +
                "Do not delete the file, do not save another wallet under its name, and do not send more coins to it until this is solved.";
    }

    /** The words where a wallet file is opened without the accounts whose keys are locked, given with what was thrown for each. */
    public static String getMissingMessage(Wallet masterWallet, Map<Wallet, KeysLockedException> missing) {
        List<Wallet> seemToFit = missing.keySet().stream().filter(wallet -> missing.get(wallet).seemsToFit()).toList();
        List<Wallet> locked = missing.keySet().stream().filter(wallet -> !missing.get(wallet).seemsToFit()).toList();

        List<String> messages = new ArrayList<>();
        if(!locked.isEmpty()) {
            messages.add(getLockedAccountsMessage(masterWallet, locked));
        }
        if(!seemToFit.isEmpty()) {
            boolean one = seemToFit.size() == 1;
            messages.add((one ? "The account " : "The accounts ") + getNames(seemToFit) + (one ? " was" : " were") + " not opened. " + getNotRealKeysMessage(one));
        }

        return String.join("\n\n", messages);
    }

    private static String getNotRealKeysMessage(boolean one) {
        return "Your password seems to fit, but what comes out are not " + (one ? "its" : "their") + " real keys. " +
                "An earlier version may have shown addresses for " + (one ? "it" : "them") + " that your seed words do not restore. " + NOT_REAL_KEYS_ADVICE;
    }

    private static String getNames(List<Wallet> wallets) {
        return wallets.stream().map(Wallet::getDisplayName).collect(Collectors.joining(", "));
    }

    private static String getLockedAccountsMessage(Wallet masterWallet, List<Wallet> missing) {
        String names = getNames(missing);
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
