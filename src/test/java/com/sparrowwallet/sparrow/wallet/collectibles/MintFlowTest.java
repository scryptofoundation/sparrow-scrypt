package com.sparrowwallet.sparrow.wallet.collectibles;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.address.Address;
import com.sparrowwallet.drongo.crypto.Argon2KeyDeriver;
import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.ordinals.*;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.*;
import com.sparrowwallet.drongo.wallet.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class MintFlowTest {
    private static final List<String> WORDS = List.of("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "));
    private Coin previousCoin;
    private Wallet taproot;

    private static Wallet wallet(String name, ScriptType scriptType, KeystoreSource source) throws Exception {
        DeterministicSeed seed = new DeterministicSeed(new ArrayList<>(WORDS), "", 0, DeterministicSeed.Type.BIP39);
        Wallet wallet = new Wallet(name);
        wallet.setPolicyType(PolicyType.SINGLE_HD);
        wallet.setScriptType(scriptType);
        Keystore keystore = Keystore.fromSeed(seed, PolicyType.SINGLE_HD, scriptType.getDefaultDerivation());
        if(source != KeystoreSource.SW_SEED) {
            keystore.setSeed(null);
            keystore.setMasterPrivateExtendedKey(null);
            keystore.setSource(source);
        }
        wallet.getKeystores().add(keystore);
        wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, scriptType, wallet.getKeystores(), 1));
        wallet.setCoin(Coin.LITECOIN);
        wallet.getNode(KeyPurpose.RECEIVE).fillToIndex(10);
        wallet.getNode(KeyPurpose.CHANGE).fillToIndex(10);
        return wallet;
    }

    @BeforeEach
    public void setUp() throws Exception {
        previousCoin = Coin.beginScope(Coin.LITECOIN);
        taproot = wallet("taproot", ScriptType.P2TR, KeystoreSource.SW_SEED);
    }

    @AfterEach
    public void tearDown() {
        Coin.endScope(previousCoin);
    }

    private Transaction commit(InscriptionMint.Plan plan) throws Exception {
        WalletNode node = taproot.getNode(KeyPurpose.CHANGE).getChildren().stream().reduce((a, b) -> b).orElseThrow();
        Transaction tx = new Transaction();
        tx.addInput(Sha256Hash.ZERO_HASH, 7, new Script(new byte[] {7}));
        tx.addOutput(200_000, node.getAddress());
        Sha256Hash hash = tx.getTxId();
        taproot.updateTransactions(Map.of(hash, new BlockTransaction(hash, 100, new Date(), 0L, tx)));
        BlockTransactionHashIndex utxo = new BlockTransactionHashIndex(hash, 100, new Date(), 0L, 0, 200_000);
        node.getTransactionOutputs().add(utxo);
        return InscriptionMint.commit(taproot, plan, List.of(new CollectibleTransactions.Pinned(utxo, node)), 2.0, 1.0).getTransaction();
    }

    @Test
    public void fundingWalletIsTheOpenPublicWallet() throws Exception {
        Wallet segwit = wallet("segwit", ScriptType.P2WPKH, KeystoreSource.SW_SEED);
        Assertions.assertSame(segwit, MintFlow.fundingWallet(segwit));
        Assertions.assertSame(taproot, MintFlow.fundingWallet(taproot));
        Wallet legacy = wallet("legacy", ScriptType.P2PKH, KeystoreSource.SW_SEED);
        Assertions.assertSame(legacy, MintFlow.fundingWallet(legacy));
    }

    @Test
    public void mwebStartsWithPegOutToTaproot() throws Exception {
        Wallet mweb = new Wallet("mweb");
        mweb.setPolicyType(PolicyType.SINGLE_HD);
        mweb.setScriptType(ScriptType.MWEB);
        mweb.setCoin(Coin.LITECOIN);
        Assertions.assertTrue(MintFlow.needsPegOut(mweb));
        Assertions.assertFalse(MintFlow.needsPegOut(taproot));

        WalletNode revealNode = taproot.getFreshNode(KeyPurpose.RECEIVE);
        InscriptionMint.Plan plan = MintFlow.plan(revealNode, Inscription.text("hello litecoin"), null, 2.0);
        Payment pegOut = MintFlow.pegOutForMint(taproot, plan, 2.0);
        Assertions.assertEquals(ScriptType.P2TR, pegOut.getAddress().getScriptType());
        Assertions.assertNotEquals(ScriptType.MWEB, pegOut.getAddress().getScriptType());
        Assertions.assertTrue(taproot.getWalletAddresses().containsKey(pegOut.getAddress()), "lands in the taproot wallet");
        //Postage, the reveal fee and the commit fee (one taproot input, the commit output and change: 154 vB)
        Assertions.assertEquals(plan.commitValue() + (long)Math.ceil(154 * 2.0), pegOut.getAmount());
        Assertions.assertTrue(pegOut.getAmount() > CollectibleTransactions.POSTAGE + plan.revealFee());
    }

    @Test
    public void encryptedTaprootChildDecryptsForTheReveal() throws Exception {
        Wallet segwit = wallet("segwit", ScriptType.P2WPKH, KeystoreSource.SW_SEED);
        Wallet child = segwit.addTaprootChildWallet();
        //Encrypted the way SameSeedChildWallets does it: the taproot child is not nested, so it is encrypted on its own
        Argon2KeyDeriver keyDeriver = new Argon2KeyDeriver();
        Key key = keyDeriver.deriveKey("pass");
        child.encrypt(key);
        segwit.encrypt(key);
        Assertions.assertTrue(segwit.isEncrypted());
        Assertions.assertTrue(child.isEncrypted());
        //Decrypting the master leaves its taproot child encrypted
        Wallet decryptedMaster = segwit.copy();
        decryptedMaster.decrypt("pass");
        Assertions.assertTrue(decryptedMaster.getChildWallet(child.getName()).isEncrypted());

        WalletNode node = child.getFreshNode(KeyPurpose.RECEIVE);
        Wallet decrypted = child.copy();
        decrypted.decrypt("pass");
        Assertions.assertFalse(decrypted.isEncrypted());
        Assertions.assertArrayEquals(node.getPubKey().getPubKey(),
                decrypted.getKeystores().getFirst().getKey(new WalletNode(decrypted, node.getDerivationPath())).getPubKey());
        Assertions.assertTrue(child.isEncrypted(), "the open wallet stays encrypted");
        decrypted.clearPrivate();

        Wallet funding = segwit.copy();
        funding.decrypt("pass");
        Assertions.assertFalse(funding.isEncrypted());
        funding.clearPrivate();
    }

    @Test
    public void finishOffersAFileForEveryContentType() {
        //A .txt file minted from disk may hold line endings a text box cannot reproduce
        Assertions.assertEquals(EnumSet.of(MintInscriptionDialog.Source.FILE, MintInscriptionDialog.Source.TEXT),
                MintInscriptionDialog.finishSources(Inscription.TEXT));
        Assertions.assertEquals(EnumSet.of(MintInscriptionDialog.Source.FILE), MintInscriptionDialog.finishSources("image/png"));
    }

    @Test
    public void hardwareAndWatchOnlyAreRefused() throws Exception {
        Assertions.assertTrue(MintFlow.refusal(taproot).isEmpty());
        Assertions.assertTrue(MintFlow.refusal(wallet("segwit", ScriptType.P2WPKH, KeystoreSource.SW_SEED)).isEmpty());

        String hardware = MintFlow.refusal(wallet("hw", ScriptType.P2WPKH, KeystoreSource.HW_USB)).orElseThrow();
        Assertions.assertTrue(hardware.contains("hardware wallet"), hardware);
        String watch = MintFlow.refusal(wallet("watch", ScriptType.P2WPKH, KeystoreSource.SW_WATCH)).orElseThrow();
        Assertions.assertTrue(watch.contains("watch-only"), watch);

        //Dogecoin mints as Doginals, not by commit and reveal; Bellscoin mints here
        Wallet dogecoin = wallet("doge", ScriptType.P2PKH, KeystoreSource.SW_SEED);
        dogecoin.setCoin(Coin.DOGECOIN);
        String doge = MintFlow.refusal(dogecoin).orElseThrow();
        Assertions.assertTrue(doge.contains("Doginals"), doge);
        Assertions.assertFalse(doge.contains("Litecoin"), doge);
        Wallet bells = wallet("bells", ScriptType.P2TR, KeystoreSource.SW_SEED);
        bells.setCoin(Coin.BELLSCOIN);
        Assertions.assertTrue(MintFlow.refusal(bells).isEmpty());
        Wallet bellsHardware = wallet("bells hw", ScriptType.P2TR, KeystoreSource.HW_USB);
        bellsHardware.setCoin(Coin.BELLSCOIN);
        Assertions.assertTrue(MintFlow.refusal(bellsHardware).orElseThrow().contains("hardware wallet"));
        Wallet lucky = wallet("lucky", ScriptType.P2PKH, KeystoreSource.SW_SEED);
        lucky.setCoin(Coin.LUCKYCOIN);
        Assertions.assertTrue(MintFlow.refusal(lucky).isPresent());
    }

    private Wallet bellscoinTaproot() throws Exception {
        Wallet bells = wallet("bells", ScriptType.P2TR, KeystoreSource.SW_SEED);
        bells.setCoin(Coin.BELLSCOIN);
        return bells;
    }

    private List<CollectibleTransactions.Pinned> fund(Wallet wallet, long value) {
        WalletNode node = wallet.getNode(KeyPurpose.CHANGE).getChildren().stream().reduce((a, b) -> b).orElseThrow();
        Transaction tx = new Transaction();
        tx.addInput(Sha256Hash.ZERO_HASH, 9, new Script(new byte[] {9}));
        tx.addOutput(value, node.getAddress());
        Sha256Hash hash = tx.getTxId();
        wallet.updateTransactions(Map.of(hash, new BlockTransaction(hash, 100, new Date(), 0L, tx)));
        BlockTransactionHashIndex utxo = new BlockTransactionHashIndex(hash, 100, new Date(), 0L, 0, value);
        node.getTransactionOutputs().add(utxo);
        return List.of(new CollectibleTransactions.Pinned(utxo, node));
    }

    @Test
    public void bellscoinMintScopesToItsCoin() throws Exception {
        //The Litecoin tab's scope is the focused one; the Bellscoin wallet's mint still follows Bellscoin
        Assertions.assertEquals(Coin.LITECOIN, Coin.get());
        Wallet bells = bellscoinTaproot();
        WalletNode node = MintFlow.revealNode(bells);
        InscriptionMint.Plan plan = MintFlow.plan(node, Inscription.text("hello bellscoin"), null, 2.0);
        Assertions.assertEquals(1_000, plan.postage());
        Assertions.assertEquals(Coin.BELLSCOIN, plan.coin());
        //A rate the Litecoin server reported never floors a Bellscoin fee; Litecoin keeps the app's rate
        Assertions.assertEquals(Coin.BELLSCOIN.getMinRelayFeeRate(), MintFlow.minRelayFeeRate(Coin.BELLSCOIN, Coin.LITECOIN, 5.0));
        Assertions.assertEquals(5.0, MintFlow.minRelayFeeRate(Coin.BELLSCOIN, Coin.BELLSCOIN, 5.0));
        Assertions.assertEquals(5.0, MintFlow.minRelayFeeRate(Coin.LITECOIN, Coin.BELLSCOIN, 5.0));

        double floor = Coin.BELLSCOIN.getMinRelayFeeRate();
        WalletTransaction commit = MintFlow.buildCommit(bells, plan, fund(bells, 500_000), floor / 4, floor);
        Transaction tx = commit.getTransaction();
        Assertions.assertTrue(commit.getFee() >= Math.ceil(tx.getVirtualSize() * floor), "fee " + commit.getFee());
        Assertions.assertEquals(plan.commitAddress().getOutputScript(), tx.getOutputs().getFirst().getScript());
        for(TransactionInput input : tx.getInputs()) {
            Assertions.assertEquals(0xffffffffL, input.getSequenceNumber());
        }
        Assertions.assertEquals(Coin.LITECOIN, Coin.get());

        //Postage is checked against the plan's coin
        Assertions.assertDoesNotThrow(() -> MintFlow.checkCommit(new PendingMint(PendingMint.Kind.INSCRIPTION, node.getDerivationPath(), plan.scriptHash(),
                tx.getTxId(), 0, plan.commitValue(), Inscription.TEXT, null), plan, tx.getOutputs().getFirst()));
    }

    @Test
    public void bellscoinTextHasNoLitecoin() throws Exception {
        Wallet bells = bellscoinTaproot();
        WalletNode node = MintFlow.revealNode(bells);
        InscriptionMint.Plan plan = MintFlow.plan(node, Inscription.text("hello bellscoin"), null, 2.0);
        WalletTransaction commit = MintFlow.buildCommit(bells, plan, fund(bells, 500_000), 2.0, 1.0);
        MintFlow.Request request = new MintFlow.Request(plan.inscription(), null, 2.0, true);
        PendingMint pending = new PendingMint(PendingMint.Kind.INSCRIPTION, node.getDerivationPath(), plan.scriptHash(), commit.getTransaction().getTxId(), 0,
                plan.commitValue(), Inscription.TEXT, null);
        for(String text : List.of(MintFlow.confirmText(bells, bells, request, plan, commit), MintFlow.forgetText(bells, pending))) {
            Assertions.assertFalse(text.toLowerCase(Locale.ROOT).contains("lit"), text);
            Assertions.assertFalse(text.contains("LTC"), text);
            Assertions.assertTrue(text.contains("sats"), text);
            Assertions.assertFalse(text.contains("—"), text);
        }
        Assertions.assertTrue(MintFlow.confirmText(bells, bells, request, plan, commit).contains("BELLS"));
        //Litecoin keeps its words
        Assertions.assertTrue(MintFlow.forgetText(taproot, pending).contains("lits"));
    }

    @Test
    public void pendingRecordHoldsOnlyRecoveryData() throws Exception {
        WalletNode node = taproot.getFreshNode(KeyPurpose.RECEIVE);
        InscriptionMint.Plan plan = MintFlow.plan(node, Inscription.text("hello litecoin"), null, 2.0);
        Assertions.assertEquals(node.getAddress(), plan.destination());
        Assertions.assertArrayEquals(node.getPubKey().getPubKeyXCoord(), plan.revealKey().getPubKeyXCoord());

        Transaction commit = commit(plan);
        PendingMint mint = MintFlow.pendingRecord(plan, node, commit, null);
        Assertions.assertEquals(PendingMint.Kind.INSCRIPTION, mint.getKind());
        Assertions.assertEquals(node.getDerivationPath(), mint.getKeyPath());
        Assertions.assertArrayEquals(plan.scriptHash(), mint.getScriptHash());
        Assertions.assertEquals(commit.getTxId(), mint.getCommitTxid());
        Assertions.assertEquals(0, mint.getCommitVout());
        Assertions.assertEquals(plan.commitValue(), mint.getCommitValue());
        Assertions.assertEquals(Inscription.TEXT, mint.getContentType());
        Assertions.assertNull(mint.getEtching());
    }

    @Test
    public void finishChecksTheContent() throws Exception {
        WalletNode node = taproot.getFreshNode(KeyPurpose.RECEIVE);
        byte[] content = "the original".getBytes(StandardCharsets.UTF_8);
        InscriptionMint.Plan plan = MintFlow.plan(node, new Inscription("text/plain;charset=utf-8", content, null), null, 3.0);
        Transaction commit = commit(plan);
        PendingMint mint = MintFlow.pendingRecord(plan, node, commit, null);

        InscriptionMint.Plan rebuilt = MintFlow.rebuild(mint, taproot, content);
        Assertions.assertEquals(plan.commitAddress(), rebuilt.commitAddress());
        Assertions.assertEquals(node.getAddress(), rebuilt.destination());
        Assertions.assertDoesNotThrow(() -> MintFlow.checkCommit(mint, rebuilt, commit.getOutputs().get(0)));

        IllegalArgumentException wrong = Assertions.assertThrows(IllegalArgumentException.class,
                () -> MintFlow.rebuild(mint, taproot, "something else".getBytes(StandardCharsets.UTF_8)));
        Assertions.assertTrue(wrong.getMessage().contains("not the content"), wrong.getMessage());

        IllegalArgumentException replaced = Assertions.assertThrows(IllegalArgumentException.class,
                () -> MintFlow.checkCommit(mint, rebuilt, commit.getOutputs().get(1)));
        Assertions.assertTrue(replaced.getMessage().contains("replaced"), replaced.getMessage());
    }

    @Test
    public void etchWaitsForSixConfirmations() throws Exception {
        WalletNode node = taproot.getFreshNode(KeyPurpose.RECEIVE);
        Runestone.Etching etching = new Runestone.Etching(RuneName.parse("SPARROW•SCRYPT•TEST"), 2, (int)'S', BigInteger.valueOf(1_000), null, false);
        Inscription inscription = MintFlow.etchInscription(etching, null, null);
        Assertions.assertEquals(Inscription.TEXT, inscription.contentType());
        Assertions.assertArrayEquals("SPARROW•SCRYPT•TEST".getBytes(StandardCharsets.UTF_8), inscription.body());
        Assertions.assertArrayEquals(etching.name().commitment(), inscription.runeCommitment());

        InscriptionMint.Plan plan = MintFlow.plan(node, inscription, etching, 2.0);
        PendingMint mint = MintFlow.pendingRecord(plan, node, commit(plan), etching);
        Assertions.assertEquals(PendingMint.Kind.ETCH, mint.getKind());
        Assertions.assertEquals(etching, mint.getEtching());
        for(int confirmations = 0; confirmations < InscriptionMint.COMMIT_CONFIRMATIONS; confirmations++) {
            String wait = MintFlow.revealWait(mint, confirmations).orElseThrow();
            Assertions.assertTrue(wait.contains(confirmations + " of 6"), wait);
        }
        Assertions.assertTrue(MintFlow.revealWait(mint, 6).isEmpty());

        //The default etch body is rebuilt from the record alone
        Assertions.assertEquals(plan.commitAddress(), MintFlow.rebuild(mint, taproot, null).commitAddress());

        PendingMint text = MintFlow.pendingRecord(MintFlow.plan(node, Inscription.text("x"), null, 2.0), node, commit(plan), null);
        Assertions.assertTrue(MintFlow.revealWait(text, 0).isEmpty());

        byte[] image = new byte[] {1, 2, 3};
        Inscription withImage = MintFlow.etchInscription(etching, "image/png", image);
        Assertions.assertEquals("image/png", withImage.contentType());
        Assertions.assertArrayEquals(image, withImage.body());
    }

    @Test
    public void revealGoesToAChosenDestinationAndSurvivesAResume() throws Exception {
        Wallet segwit = wallet("segwit", ScriptType.P2WPKH, KeystoreSource.SW_SEED);
        Address destination = segwit.getFreshNode(KeyPurpose.RECEIVE).getAddress();
        WalletNode node = taproot.getFreshNode(KeyPurpose.RECEIVE);
        byte[] content = "token".getBytes(StandardCharsets.UTF_8);
        InscriptionMint.Plan plan = MintFlow.plan(node, new Inscription(Inscription.TEXT, content, null), null, 2.0, destination);
        Assertions.assertEquals(destination, plan.destination());
        Transaction commit = commit(plan);
        Transaction reveal = InscriptionMint.reveal(plan, commit.getOutputs().getFirst(), taproot.getKeystores().getFirst().getKey(node));
        Assertions.assertEquals(destination.getOutputScript(), reveal.getOutputs().getFirst().getScript());

        PendingMint mint = MintFlow.pendingRecord(plan, node, commit, null);
        Assertions.assertEquals(destination.toString(), mint.getDestination());
        InscriptionMint.Plan rebuilt = MintFlow.rebuild(mint, taproot, content);
        Assertions.assertEquals(destination, rebuilt.destination());
        Assertions.assertEquals(ScriptType.P2WPKH, rebuilt.destination().getScriptType());
        Assertions.assertEquals(plan.commitAddress(), rebuilt.commitAddress());

        //No destination, or the node's own address: nothing stored, rebuilds to the node's taproot address
        InscriptionMint.Plan own = MintFlow.plan(node, new Inscription(Inscription.TEXT, content, null), null, 2.0, null);
        Assertions.assertEquals(node.getAddress(), own.destination());
        PendingMint ownMint = MintFlow.pendingRecord(own, node, commit(own), null);
        Assertions.assertNull(ownMint.getDestination());
        Assertions.assertEquals(node.getAddress(), MintFlow.rebuild(ownMint, taproot, content).destination());
        PendingMint explicitOwn = MintFlow.pendingRecord(MintFlow.plan(node, new Inscription(Inscription.TEXT, content, null), null, 2.0, node.getAddress()),
                node, commit(own), null);
        Assertions.assertNull(explicitOwn.getDestination());
    }
}
