package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.sparrow.io.StorageException;

import java.util.List;

/** Thrown where a password change was stopped before anything was changed. */
public class PasswordNotChangedException extends StorageException {
    public static final String TITLE = "Password not changed";
    public static final String ACCOUNTS_CHANGED = "An account of this wallet was added or changed meanwhile. Nothing was changed. Please try again.";

    private final boolean copyDropped;

    public PasswordNotChangedException(String message, boolean copyDropped) {
        super(message);
        this.copyDropped = copyDropped;
    }

    /** Whether the settings page has a fresh copy of the wallet now, without the changes made in it. */
    public boolean isCopyDropped() {
        return copyDropped;
    }

    /** The words for accounts which are not in the wallet file yet, so that their keys cannot be changed there. */
    public static String getUnsavedMessage(List<String> accountNames) {
        if(accountNames.size() == 1) {
            return "The account " + accountNames.getFirst() + " is new and not saved yet. Nothing was changed. " +
                    "Open its Settings and press Apply, or remove the account. Then change the password.";
        }

        return "The accounts " + String.join(", ", accountNames) + " are new and not saved yet. Nothing was changed. " +
                "Open their Settings and press Apply, or remove the accounts. Then change the password.";
    }
}
