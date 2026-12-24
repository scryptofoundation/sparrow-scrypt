package com.sparrowwallet.sparrow.io;

import com.sparrowwallet.drongo.crypto.ChildNumber;
import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.LitVmLink;
import com.sparrowwallet.drongo.wallet.MasterPrivateExtendedKey;
import com.sparrowwallet.drongo.wallet.MnemonicException;
import com.sparrowwallet.drongo.wallet.Wallet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Decrypts the keys of a wallet, and looks whether keys came out. The padding is all that tells a wrong key, and it fits by chance about once in 256
 * times. The keystore's public key cannot tell it: it is not in the wallet file, but derived from what was decrypted when the wallet was opened.
 */
public class KeysCheck {
    private static final int PRIVATE_KEY_LENGTH_BYTES = 64;
    private static final int REPLACEMENT_CHARACTER = 0xFFFD;     //what is decoded where bytes are not UTF-8

    private KeysCheck() {
    }

    /** Whether a keystore of the wallet is encrypted. Wallet.isEncrypted also says so for a LitVM link alone, which may be locked with another password. */
    public static boolean isLocked(Wallet wallet) {
        return wallet.getKeystores().stream().anyMatch(Keystore::isEncrypted) || wallet.getChildWallets().stream().anyMatch(child -> child.isNested() && isLocked(child));
    }

    /**
     * Looks whether the key opens the wallet with its LitVM link, so that the wallet can be decrypted with it and encrypted again. The wallet stays as it is.
     *
     * @throws KeysLockedException where the key is not the one of every keystore
     * @throws StorageException where it does not open the LitVM link
     */
    public static void check(Wallet wallet, Key key) throws StorageException {
        Wallet copy = wallet.copy();
        decrypt(copy, key);
        for(int i = 0; i < wallet.getKeystores().size(); i++) {
            //A copy shares the words of a seed that was not encrypted
            if(wallet.getKeystores().get(i).isEncrypted()) {
                copy.getKeystores().get(i).clearPrivate();
            }
        }
        if(LitVmLinks.isLocked(wallet, key)) {
            throw new StorageException(LitVmLinks.LOCKED);
        }
    }

    /**
     * Whether the decrypted keystores give the public keys the wallet has. Only for a wallet that was opened: its public keys were derived from keys
     * that were found to be right.
     */
    static boolean matchPublicKeys(Wallet wallet) {
        return wallet.getKeystores().stream().filter(Keystore::hasMasterPrivateKey).allMatch(keystore -> matchesPublicKey(keystore, wallet.getPolicyType()));
    }

    private static boolean matchesPublicKey(Keystore keystore, PolicyType policyType) {
        try {
            List<ChildNumber> derivation = keystore.getKeyDerivation().getDerivation();
            Keystore derived = keystore.hasSeed() ? Keystore.fromSeed(keystore.getSeed(), policyType, derivation) :
                    Keystore.fromMasterPrivateExtendedKey(keystore.getMasterPrivateExtendedKey(), policyType, derivation);
            if(keystore.getExtendedPublicKey() != null) {
                return keystore.getExtendedPublicKey().equals(derived.getExtendedPublicKey());
            }
            return keystore.getSilentPaymentScanAddress() != null && keystore.getSilentPaymentScanAddress().equals(derived.getSilentPaymentScanAddress());
        } catch(MnemonicException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Decrypts the keystores. A LitVM link is decrypted along with them where the key opens it, and otherwise stays locked as it is.
     *
     * @throws KeysLockedException where the key is not the one of every keystore. The wallet is then not to be used any more
     */
    public static void decrypt(Wallet wallet, Key key) throws KeysLockedException {
        List<Keystore> lockedKeystores = wallet.getKeystores().stream().map(Keystore::copy).toList();
        List<Wallet> wallets = new ArrayList<>(List.of(wallet));
        wallet.getChildWallets().stream().filter(Wallet::isNested).forEach(wallets::add);
        List<LitVmLink> links = new ArrayList<>();
        for(Wallet linked : wallets) {
            links.add(linked.getLitVmLink());
            linked.setLitVmLink(null);
        }

        try {
            wallet.decrypt(key);
            for(int i = 0; i < lockedKeystores.size(); i++) {
                DeterministicSeed lockedSeed = lockedKeystores.get(i).getSeed();
                MasterPrivateExtendedKey lockedPrivateKey = lockedKeystores.get(i).getMasterPrivateExtendedKey();
                if(lockedSeed != null && lockedSeed.isEncrypted() && !isText(wallet.getKeystores().get(i).getSeed())) {
                    throw new KeysLockedException(true, new IllegalStateException("The decrypted seed is not text"));
                }
                if(lockedPrivateKey != null && lockedPrivateKey.isEncrypted() && !isPrivateKey(lockedPrivateKey, key)) {
                    throw new KeysLockedException(true, new IllegalStateException("The decrypted private key has another length"));
                }
            }
        } catch(RuntimeException e) {
            throw new KeysLockedException(e);
        } finally {
            for(int i = 0; i < wallets.size(); i++) {
                wallets.get(i).setLitVmLink(links.get(i));
            }
        }

        for(Wallet linked : wallets) {
            LitVmLink link = linked.getLitVmLink();
            if(link != null && link.isEncrypted() && LitVmLinks.opens(link, key)) {
                linked.setLitVmLink(link.decrypt(key));
            }
        }
    }

    //Rather than DeterministicSeed.check, which refuses the seeds of standard Electrum wallets. A seed from an Electrum file was never checked, so that
    //signs and empty words are let through. Rubbish of a seed's length has bytes that are not UTF-8, or control characters
    private static boolean isText(DeterministicSeed seed) {
        List<String> words = seed.getMnemonicCode();
        return !words.stream().allMatch(String::isBlank) && words.stream().allMatch(word -> word.codePoints().allMatch(KeysCheck::isTextCharacter));
    }

    private static boolean isTextCharacter(int codePoint) {
        return codePoint == '\t' || codePoint == '\n' || codePoint == '\r' || (codePoint != REPLACEMENT_CHARACTER && !Character.isISOControl(codePoint));
    }

    //The length is a multiple of the block, so that a whole block of padding has to fit
    private static boolean isPrivateKey(MasterPrivateExtendedKey lockedPrivateKey, Key key) {
        byte[] decrypted = lockedPrivateKey.getEncryptionType().getCrypter().getKeyCrypter().decrypt(lockedPrivateKey.getEncryptedData(), key);
        try {
            return decrypted.length == PRIVATE_KEY_LENGTH_BYTES;
        } finally {
            Arrays.fill(decrypted, (byte)0);
        }
    }
}
