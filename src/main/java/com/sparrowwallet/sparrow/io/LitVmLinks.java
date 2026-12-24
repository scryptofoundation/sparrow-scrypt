package com.sparrowwallet.sparrow.io;

import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.wallet.LitVmLink;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.EventManager;
import com.sparrowwallet.sparrow.event.WalletLitVmChangedEvent;

import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The LitVM links in a wallet file. The one of the master wallet counts. Accounts added by earlier versions hold a copy of it, which may be locked
 * with an earlier password. No secret is removed other than by unlinking.
 */
public class LitVmLinks {
    public static final String LOCKED_TITLE = "LitVM Key Locked";
    public static final String LOCKED = "The LitVM key of this wallet is still locked with an earlier password. Your accounts are not affected.";
    public static final String LOCKED_AT_IMPORT = "The LitVM key in this file is locked with an earlier password and cannot be opened in the imported wallet. Your accounts are not affected. " +
            "Keep the file you import from and its passwords. If you are about to replace a wallet of the same name, copy its file to another place first.";

    private LitVmLinks() {
    }

    /** Whether the wallet's link has a secret which the key does not open. The key is null where the wallet file has no password. */
    public static boolean isLocked(Wallet wallet, Key key) {
        return wallet.getLitVmLink() != null && !opens(wallet.getLitVmLink(), key);
    }

    /** Whether the secret can be read with the key. The address stored beside it tells it for certain. */
    static boolean opens(LitVmLink link, Key key) {
        if(!link.isEncrypted()) {
            return true;
        }
        if(key == null) {
            return false;
        }

        LitVmLink decrypted = null;
        try {
            decrypted = link.decrypt(key);
            decrypted.getAccount(null);
            return true;
        } catch(Exception e) {
            return false;
        } finally {
            if(decrypted != null) {
                decrypted.clear();
            }
        }
    }

    /** The wallets of the file which hold a link, the master wallet first, also those which were not opened. */
    public static List<Wallet> getLinkedWallets(Wallet masterWallet) {
        return Stream.concat(Stream.of(masterWallet), masterWallet.getChildWallets().stream()).filter(wallet -> wallet.getLitVmLink() != null).toList();
    }

    /** What unlinking removes besides the account of the first linked wallet, or an empty string. */
    public static String getOtherAccounts(Wallet masterWallet) {
        List<Wallet> linkedWallets = getLinkedWallets(masterWallet);
        String others = linkedWallets.stream()
                .filter(wallet -> wallet.getLitVmLink().isSeparateAccount() && !wallet.getLitVmLink().getAddress().equals(linkedWallets.getFirst().getLitVmLink().getAddress()))
                .map(wallet -> wallet.getLitVmLink().getAddress() + " (in " + wallet.getDisplayName() + ")").collect(Collectors.joining("\n"));
        return others.isEmpty() ? "" : "This wallet file also holds the key of another LitVM account, which is removed too:\n" + others;
    }

    /** Removes the link from every wallet of the file. An account that was not opened has no form that would write the change, so it is written from here. */
    public static void unlink(Wallet masterWallet, Storage storage) throws IOException, StorageException {
        for(Wallet wallet : getLinkedWallets(masterWallet)) {
            LitVmLink link = wallet.getLitVmLink();
            wallet.setLitVmLink(null);
            link.clear();
            EventManager.get().post(new WalletLitVmChangedEvent(wallet));
            storage.updateWallet(wallet);
        }
    }
}
