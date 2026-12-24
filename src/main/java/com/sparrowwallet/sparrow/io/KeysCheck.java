package com.sparrowwallet.sparrow.io;

import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.MasterPrivateExtendedKey;
import com.sparrowwallet.drongo.wallet.Wallet;

import java.util.Arrays;
import java.util.List;

/**
 * Decrypts the keys of a wallet, and looks whether keys came out. The padding is all that tells a wrong key, and it fits by chance about once in 256
 * times. The keystore's public key cannot tell it: it is not in the wallet file, but derived from what was decrypted when the wallet was opened.
 */
public class KeysCheck {
    private static final int PRIVATE_KEY_LENGTH_BYTES = 64;

    private KeysCheck() {
    }

    /** @throws KeysLockedException where the key is not the one of every keystore. The wallet is then not to be used any more */
    public static void decrypt(Wallet wallet, Key key) throws KeysLockedException {
        List<Keystore> lockedKeystores = wallet.getKeystores().stream().map(Keystore::copy).toList();

        try {
            wallet.decrypt(key);
            for(int i = 0; i < lockedKeystores.size(); i++) {
                DeterministicSeed lockedSeed = lockedKeystores.get(i).getSeed();
                MasterPrivateExtendedKey lockedPrivateKey = lockedKeystores.get(i).getMasterPrivateExtendedKey();
                if(lockedSeed != null && lockedSeed.isEncrypted() && !isWords(wallet.getKeystores().get(i).getSeed())) {
                    throw new IllegalStateException("The decrypted seed is not made of words");
                }
                if(lockedPrivateKey != null && lockedPrivateKey.isEncrypted() && !isPrivateKey(lockedPrivateKey, key)) {
                    throw new IllegalStateException("The decrypted private key has another length");
                }
            }
        } catch(RuntimeException e) {
            throw new KeysLockedException(e);
        }
    }

    //Rather than DeterministicSeed.check, which refuses the seeds of standard Electrum wallets. Rubbish of a seed's length does not consist of letters only
    private static boolean isWords(DeterministicSeed seed) {
        return !seed.getMnemonicCode().isEmpty() && seed.getMnemonicCode().stream().allMatch(word -> !word.isEmpty() && word.codePoints().allMatch(KeysCheck::isWordCharacter));
    }

    private static boolean isWordCharacter(int codePoint) {
        int type = Character.getType(codePoint);
        return Character.isLetterOrDigit(codePoint) || type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK;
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
