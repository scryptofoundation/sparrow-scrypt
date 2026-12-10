package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.MnemonicException;
import com.sparrowwallet.drongo.wallet.Wallet;

import java.util.ArrayList;
import java.util.List;

/**
 * Makes a wallet for another coin from the seed words of a wallet that is already open, so the words are never shown or
 * typed again. The new wallet is what File &gt; New Wallet gives for that coin when the same words are entered: the coin's
 * default script type at its default path. Nothing of the source wallet's keys, addresses or history is carried over.
 */
public final class SameSeedCoinWallets {
    private SameSeedCoinWallets() {}

    /** Why this wallet's seed cannot be used, or null when it can. Readable while the wallet is still encrypted. */
    public static String refusal(Wallet masterWallet) {
        if(masterWallet.getPolicyType() != PolicyType.SINGLE_HD || masterWallet.getKeystores().size() != 1) {
            return "Only a single signature wallet can be used.";
        }

        Keystore keystore = masterWallet.getKeystores().getFirst();
        if(!keystore.hasSeed()) {
            return "This wallet does not hold its seed words. Hardware, watch only and private key wallets cannot be used.";
        }

        DeterministicSeed seed = keystore.getSeed();
        if(seed.getType() != DeterministicSeed.Type.BIP39) {
            return "This wallet's seed is not a BIP39 seed. Other coins' wallets are made from BIP39 words only.";
        }

        //A passphrase is part of the keys. It is asked for when the wallet opens and is not kept, so a wallet made here
        //could silently be the one without it.
        if(seed.needsPassphrase()) {
            return "This wallet's seed has a passphrase. Make the other coin's wallet with File > New Wallet and enter the words and the passphrase there.";
        }

        return null;
    }

    /** The coins a wallet can be made for: every coin of this network but the source wallet's own. */
    public static List<Coin> targets(Wallet masterWallet) {
        List<Coin> coins = new ArrayList<>(Coin.availableOn(Network.get()));
        coins.remove(masterWallet.getCoin());
        return coins;
    }

    /** As File &gt; New Wallet chooses: Native Segwit where the coin has it, Legacy otherwise. */
    public static ScriptType defaultScriptType(Coin coin) {
        return coin.supports(ScriptType.P2WPKH) ? ScriptType.P2WPKH : ScriptType.P2PKH;
    }

    /**
     * @param decryptedSource the source master wallet, or a copy of it, with its seed words readable. It is only read.
     * @return a new unencrypted wallet for the coin, holding its own copy of the words
     */
    public static Wallet derive(Wallet decryptedSource, Coin coin, String name) {
        String refusal = refusal(decryptedSource);
        if(refusal != null) {
            throw new IllegalArgumentException(refusal);
        }
        if(coin == null || coin == decryptedSource.getCoin()) {
            throw new IllegalArgumentException("Choose a coin other than the wallet's own.");
        }
        if(name == null || name.isBlank()) {
            throw new IllegalArgumentException("The new wallet needs a name.");
        }

        DeterministicSeed sourceSeed = decryptedSource.getKeystores().getFirst().getSeed();
        if(sourceSeed.isEncrypted() || sourceSeed.getMnemonicCode() == null || sourceSeed.getMnemonicCode().isEmpty()) {
            throw new IllegalStateException("The wallet must be unlocked to use its seed.");
        }

        //Derivation defaults and key headers resolve the active coin, which on the FX thread is the focused tab's
        Coin previousCoin = Coin.beginScope(coin);
        try {
            ScriptType scriptType = defaultScriptType(coin);
            DeterministicSeed seed = new DeterministicSeed(new ArrayList<>(sourceSeed.getMnemonicCode()), "", sourceSeed.getCreationTimeMillis(), DeterministicSeed.Type.BIP39);
            Keystore keystore = Keystore.fromSeed(seed, PolicyType.SINGLE_HD, scriptType.getDefaultDerivation());

            Wallet wallet = new Wallet(name.trim());
            wallet.setCoin(coin);
            wallet.setNetwork(Network.get());
            wallet.setPolicyType(PolicyType.SINGLE_HD);
            wallet.setScriptType(scriptType);
            wallet.getKeystores().add(keystore);
            wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, scriptType, wallet.getKeystores(), 1));
            return wallet;
        } catch(MnemonicException e) {
            throw new IllegalStateException("The seed could not be read.", e);
        } finally {
            Coin.endScope(previousCoin);
        }
    }
}
