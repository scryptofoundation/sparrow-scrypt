package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.io.Bip39;
import com.sparrowwallet.sparrow.io.CakeWallet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class SameSeedCoinWalletsTest {
    private static final List<String> WORDS = Arrays.asList("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "));

    @BeforeEach
    public void setUp() {
        Network.set(Network.MAINNET);
    }

    @AfterEach
    public void tearDown() {
        Network.set(null);
    }

    /** The source: a Dogecoin wallet as the Cake Wallet import makes it (BIP39, m/44'/3'/0', Legacy). */
    private static Wallet cakeDogecoin() throws Exception {
        Wallet wallet = CakeWallet.createWallet(Coin.DOGECOIN, DeterministicSeed.Type.BIP39, new ArrayList<>(WORDS), "", false);
        Assertions.assertEquals(Coin.DOGECOIN, wallet.coin());
        Assertions.assertEquals("m/44'/3'/0'", wallet.getKeystores().getFirst().getKeyDerivation().getDerivationPath());
        return wallet;
    }

    private static String firstAddress(Wallet wallet) {
        Coin previous = Coin.beginScope(wallet.getCoin());
        try {
            return wallet.getAddress(wallet.getFreshNode(KeyPurpose.RECEIVE)).toString();
        } finally {
            Coin.endScope(previous);
        }
    }

    /** What File > New Wallet gives for the coin when the same words are typed into the BIP39 pane. */
    private static Keystore typedWords(Coin coin) throws Exception {
        Coin previous = Coin.beginScope(coin);
        try {
            ScriptType scriptType = SameSeedCoinWallets.defaultScriptType(coin);
            return new Bip39().getKeystore(PolicyType.SINGLE_HD, scriptType.getDefaultDerivation(), new ArrayList<>(WORDS), "");
        } finally {
            Coin.endScope(previous);
        }
    }

    private static void assertCoinWallet(Coin coin, ScriptType scriptType, String path, String firstAddress) throws Exception {
        Wallet source = cakeDogecoin();
        String sourceAddress = firstAddress(source);

        //Made while the Dogecoin tab is the focused one
        Coin previous = Coin.beginScope(Coin.DOGECOIN);
        Wallet wallet;
        try {
            wallet = SameSeedCoinWallets.derive(source, coin, coin.toDisplayString());
        } finally {
            Coin.endScope(previous);
        }

        Assertions.assertEquals(coin, wallet.coin());
        Assertions.assertEquals(Network.MAINNET, wallet.getNetwork());
        Assertions.assertEquals(PolicyType.SINGLE_HD, wallet.getPolicyType());
        Assertions.assertEquals(scriptType, wallet.getScriptType());
        Assertions.assertTrue(wallet.isValid());
        Assertions.assertFalse(wallet.isEncrypted());
        Assertions.assertTrue(wallet.getChildWallets().isEmpty());

        Keystore keystore = wallet.getKeystores().getFirst();
        Assertions.assertEquals(path, keystore.getKeyDerivation().getDerivationPath());
        Assertions.assertEquals(DeterministicSeed.Type.BIP39, keystore.getSeed().getType());
        Assertions.assertFalse(keystore.getSeed().needsPassphrase());
        Assertions.assertEquals(WORDS, keystore.getSeed().getMnemonicCode());

        Keystore typed = typedWords(coin);
        Assertions.assertEquals(typed.getKeyDerivation().getDerivationPath(), keystore.getKeyDerivation().getDerivationPath());
        Assertions.assertEquals(typed.getKeyDerivation().getMasterFingerprint(), keystore.getKeyDerivation().getMasterFingerprint());
        Assertions.assertEquals(typed.getExtendedPublicKey(), keystore.getExtendedPublicKey());

        Assertions.assertEquals(firstAddress, firstAddress(wallet));

        //The source is only read
        Assertions.assertEquals(WORDS, source.getKeystores().getFirst().getSeed().getMnemonicCode());
        Assertions.assertEquals(sourceAddress, firstAddress(source));
        Assertions.assertEquals(Coin.DOGECOIN, source.coin());
    }

    //First addresses computed outside drongo (plain Python BIP39, BIP32, P2PKH and BIP173). The same script reproduces
    //the well-known Bitcoin, Dogecoin and Peppool addresses for these words.

    @Test
    public void pepecoin() throws Exception {
        assertCoinWallet(Coin.PEPECOIN, ScriptType.P2PKH, "m/44'/3434'/0'", "PsGyoVVSD9VTYoDZGp5FmRB2BSoE69f9ZV");
    }

    @Test
    public void luckycoin() throws Exception {
        assertCoinWallet(Coin.LUCKYCOIN, ScriptType.P2PKH, "m/44'/0'/0'", "LFiXYYLStZkivBLp7Ajp4ZcTTERsxTM1Kw");
    }

    @Test
    public void junkcoin() throws Exception {
        assertCoinWallet(Coin.JUNKCOIN, ScriptType.P2PKH, "m/44'/0'/0'", "7nEq2B6WsyPZZk28MAQw2gB4wbSdv6wtk9");
    }

    @Test
    public void bellscoin() throws Exception {
        assertCoinWallet(Coin.BELLSCOIN, ScriptType.P2WPKH, "m/84'/762'/0'", "bel1qkk3rqzv8sfs6g0wcr0eh4a5wagdva6kuma92dl");
    }

    @Test
    public void newWalletKeepsItsWordsWhenTheSourceCopyIsCleared() throws Exception {
        Wallet source = cakeDogecoin();
        Wallet copy = source.copy();
        Wallet wallet = SameSeedCoinWallets.derive(copy, Coin.PEPECOIN, "Pepecoin");
        wallet.getKeystores().getFirst().getSeed().getMnemonicCode().set(0, "zoo");
        Assertions.assertEquals(WORDS, source.getKeystores().getFirst().getSeed().getMnemonicCode());
    }

    @Test
    public void targetsLeaveOutTheSourceCoin() throws Exception {
        List<Coin> targets = SameSeedCoinWallets.targets(cakeDogecoin());
        Assertions.assertFalse(targets.contains(Coin.DOGECOIN));
        Assertions.assertTrue(targets.containsAll(List.of(Coin.LITECOIN, Coin.PEPECOIN, Coin.LUCKYCOIN, Coin.BELLSCOIN, Coin.JUNKCOIN, Coin.DINGOCOIN)));
        Assertions.assertThrows(IllegalArgumentException.class, () -> SameSeedCoinWallets.derive(cakeDogecoin(), Coin.DOGECOIN, "Dogecoin"));
    }

    @Test
    public void refusesALockedWallet() throws Exception {
        Wallet source = cakeDogecoin();
        Key key = new Key(new byte[32], new byte[16], com.sparrowwallet.drongo.crypto.EncryptionType.Deriver.ARGON2);
        source.encrypt(key);
        Assertions.assertNull(SameSeedCoinWallets.refusal(source));
        Assertions.assertThrows(IllegalStateException.class, () -> SameSeedCoinWallets.derive(source, Coin.PEPECOIN, "Pepecoin"));
    }

    @Test
    public void refusesASeedWithAPassphrase() throws Exception {
        Coin previous = Coin.beginScope(Coin.DOGECOIN);
        Wallet source;
        try {
            Keystore keystore = new Bip39().getKeystore(PolicyType.SINGLE_HD, ScriptType.P2PKH.getDefaultDerivation(), new ArrayList<>(WORDS), "extra");
            source = new Wallet("With passphrase");
            source.setCoin(Coin.DOGECOIN);
            source.setPolicyType(PolicyType.SINGLE_HD);
            source.setScriptType(ScriptType.P2PKH);
            source.getKeystores().add(keystore);
        } finally {
            Coin.endScope(previous);
        }

        Assertions.assertNotNull(SameSeedCoinWallets.refusal(source));
        Assertions.assertThrows(IllegalArgumentException.class, () -> SameSeedCoinWallets.derive(source, Coin.PEPECOIN, "Pepecoin"));
    }

    @Test
    public void refusesAnElectrumSeedAndAWatchOnlyWallet() throws Exception {
        List<String> electrumWords = Arrays.asList("wild father tree among universe such mobile favorite target dynamic credit identify".split(" "));
        Wallet electrum = CakeWallet.createWallet(Coin.LITECOIN, DeterministicSeed.Type.ELECTRUM, new ArrayList<>(electrumWords), "", false);
        Assertions.assertEquals(DeterministicSeed.Type.ELECTRUM, electrum.getKeystores().getFirst().getSeed().getType());
        Assertions.assertNotNull(SameSeedCoinWallets.refusal(electrum));

        Wallet watchOnly = cakeDogecoin();
        watchOnly.getKeystores().getFirst().setSeed(null);
        Assertions.assertNotNull(SameSeedCoinWallets.refusal(watchOnly));
    }
}
