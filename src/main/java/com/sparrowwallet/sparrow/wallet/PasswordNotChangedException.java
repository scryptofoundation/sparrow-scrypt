package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.sparrow.io.LitVmLinks;
import com.sparrowwallet.sparrow.io.StorageException;

import java.util.List;

/** Thrown where a password change was stopped before anything was changed. */
public class PasswordNotChangedException extends StorageException {
    public static final String TITLE = "Password not changed";
    public static final String ACCOUNTS_CHANGED = "An account of this wallet was added or changed meanwhile. Nothing was changed. Please try again.";
    public static final String LITVM_LOCKED = LitVmLinks.LOCKED + " The password was not changed. Unlinking LitVM deletes this key from the wallet file. Only if you have the key elsewhere, unlink it, then change the password.";

    private final boolean copyDropped;

    public PasswordNotChangedException(String message, boolean copyDropped) {
        super(message);
        this.copyDropped = copyDropped;
    }

    /** Whether the settings page has a fresh copy of the wallet now, without the changes made in it. */
    public boolean isCopyDropped() {
        return copyDropped;
    }

    /**
     * The words for accounts which are not in the wallet file yet, so that their keys cannot be changed there.
     *
     * @param namesUnique whether no other account of the wallet has one of the names. Without that, nothing is said of deleting an account
     */
    public static String getUnsavedMessage(List<String> accountNames, boolean namesUnique) {
        if(accountNames.size() == 1) {
            return "The account " + accountNames.getFirst() + " is new and not saved yet. Nothing was changed. " +
                    "Fill in its missing keys in Settings and press Apply" + (namesUnique ? ", or right-click its tab and choose Delete Account" : "") + ". Then change the password.";
        }

        return "The accounts " + String.join(", ", accountNames) + " are new and not saved yet. Nothing was changed. " +
                "Fill in their missing keys in Settings and press Apply" + (namesUnique ? ", or right-click their tabs and choose Delete Account" : "") + ". Then change the password.";
    }
}
