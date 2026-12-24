package com.sparrowwallet.sparrow.io;

/** Thrown where a password opens the wallet file but not the keys in it. */
public class KeysLockedException extends StorageException {
    public static final String TITLE = "Keys Locked";
    public static final String MESSAGE = "This password opens the wallet but not its keys. They may still be locked with your previous password. " +
            "Keep this file and all backups, and change nothing in Settings. " +
            "Until this is solved, do not receive more coins with this wallet: you may not be able to send them.";

    public KeysLockedException(Throwable cause) {
        super(MESSAGE, cause);
    }

    /** The title to show a failure to unlock a wallet's keys with. */
    public static String getTitle(Throwable exception) {
        return exception instanceof KeysLockedException ? TITLE : "Incorrect Password";
    }
}
