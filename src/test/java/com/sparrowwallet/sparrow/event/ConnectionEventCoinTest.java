package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.ExtendedKey;
import com.sparrowwallet.drongo.KeyDerivation;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.drongo.wallet.WalletNode;
import com.sparrowwallet.sparrow.net.ElectrumServer;
import com.sparrowwallet.sparrow.net.ServerException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * One app holds wallets of several coins, and every connection event says which coin's connection it came from, so that a handler does not have
 * to ask which connection is live when the event reaches it.
 */
public class ConnectionEventCoinTest {
    private static final String TEST_XPUB = "xpub6BosfCnifzxcFwrSzQiqu2DBVTshkCXacvNsWGYJVVhhawA7d4R5WSWGFNbi8Aw6ZRc1brxMyWMzG3DSSSSoekkudhUd9yLb6qx39T9nMdj";

    private static final String STATUS = "aa00000000000000000000000000000000000000000000000000000000000000";

    @BeforeEach
    public void setUp() {
        Network.set(Network.MAINNET);
    }

    @AfterEach
    public void tearDown() {
        Network.set(null);
    }

    /**
     * A Legacy script is the same bytes on every one of these chains, so the same key used on two of them has one script hash. A change reported
     * by the Dogecoin connection is matched to the Dogecoin wallet, and never to the Litecoin wallet holding the same script.
     */
    @Test
    public void aHistoryChangeMatchesOnlyAWalletOfItsCoin() {
        Wallet litecoin = legacyWallet(Coin.LITECOIN);
        Wallet dogecoin = legacyWallet(Coin.DOGECOIN);
        WalletNode litecoinNode = receiveNode(litecoin, 0);
        WalletNode dogecoinNode = receiveNode(dogecoin, 0);

        String scriptHash = ElectrumServer.getScriptHash(dogecoinNode);
        assertEquals(scriptHash, ElectrumServer.getScriptHash(litecoinNode));

        WalletNodeHistoryChangedEvent event = new WalletNodeHistoryChangedEvent(scriptHash, STATUS, Coin.DOGECOIN);
        assertEquals(Coin.DOGECOIN, event.getCoin());
        assertSame(dogecoinNode, event.getWalletNode(dogecoin));
        assertNull(event.getWalletNode(litecoin));

        //The mempool check after a broadcast has no status to report, and names its coin all the same
        WalletNodeHistoryChangedEvent mempoolEvent = new WalletNodeHistoryChangedEvent(scriptHash, Coin.LITECOIN);
        assertSame(litecoinNode, mempoolEvent.getWalletNode(litecoin));
        assertNull(mempoolEvent.getWalletNode(dogecoin));
    }

    /**
     * An event that names no coin is matched by script hash alone, as every event was before they carried one.
     */
    @Test
    public void aHistoryChangeWithoutACoinMatchesByScriptHash() {
        Wallet litecoin = legacyWallet(Coin.LITECOIN);
        Wallet dogecoin = legacyWallet(Coin.DOGECOIN);

        WalletNodeHistoryChangedEvent event = new WalletNodeHistoryChangedEvent(ElectrumServer.getScriptHash(receiveNode(litecoin, 0)), STATUS, null);
        assertSame(receiveNode(litecoin, 0), event.getWalletNode(litecoin));
        assertSame(receiveNode(dogecoin, 0), event.getWalletNode(dogecoin));
    }

    /**
     * The disconnection is posted after the connection has been forgotten, so it carries the coin of the connection that was closed.
     */
    @Test
    public void aDisconnectionCarriesTheCoinOfTheClosedConnection() {
        assertEquals(Coin.DOGECOIN, new DisconnectionEvent(Coin.DOGECOIN).getCoin());
        assertEquals(Coin.LITECOIN, new BwtShutdownEvent(Coin.LITECOIN).getCoin());

        //The app starting offline never had a connection to name
        assertNull(new DisconnectionEvent(null).getCoin());
    }

    /**
     * A connection is also a fee rates update and a mempool update, and is delivered to the handlers of both: each reads the same coin.
     */
    @Test
    public void everyConnectionEventCarriesItsCoin() {
        ConnectionEvent connection = new ConnectionEvent(List.of("ElectrumX", "1.4"), "", 800000, null, Map.of(), Set.of(), null, Coin.BELLSCOIN);
        assertEquals(Coin.BELLSCOIN, connection.getCoin());
        assertEquals(Coin.BELLSCOIN, ((FeeRatesUpdatedEvent)connection).getCoin());
        assertEquals(Coin.BELLSCOIN, ((MempoolRateSizesUpdatedEvent)connection).getCoin());

        assertEquals(Coin.DOGECOIN, new FeeRatesUpdatedEvent(Map.of(), null, null, Coin.DOGECOIN).getCoin());
        assertEquals(Coin.DOGECOIN, new MempoolRateSizesUpdatedEvent(Set.of(), Coin.DOGECOIN).getCoin());
        assertEquals(Coin.DOGECOIN, new BlockSummaryEvent(Map.of(), null, Coin.DOGECOIN).getCoin());
        assertEquals(Coin.DOGECOIN, new NewBlockEvent(800000, null, Coin.DOGECOIN).getCoin());
        assertEquals(Coin.DOGECOIN, new ChainReorgEvent(799990, Coin.DOGECOIN).getCoin());
        assertEquals(Coin.DOGECOIN, new ConnectionFailedEvent(new ServerException("Connection to server lost"), Coin.DOGECOIN).getCoin());

        Wallet wallet = legacyWallet(Coin.DOGECOIN);
        assertEquals(Coin.DOGECOIN, new WalletHistoryFailedEvent(wallet, new ServerException("Failed to subscribe"), wallet.getCoin()).getCoin());
    }

    private static WalletNode receiveNode(Wallet wallet, int index) {
        return wallet.getNode(KeyPurpose.RECEIVE).getChildren().stream().filter(node -> node.getIndex() == index).findFirst().orElseThrow();
    }

    private static Wallet legacyWallet(Coin coin) {
        Wallet wallet = new Wallet();
        wallet.setCoin(coin);
        wallet.setPolicyType(PolicyType.SINGLE_HD);
        wallet.setScriptType(ScriptType.P2PKH);
        Keystore keystore = new Keystore();
        keystore.setKeyDerivation(new KeyDerivation("00000000", "m/44'/0'/0'"));
        keystore.setExtendedPublicKey(ExtendedKey.fromDescriptor(TEST_XPUB));
        wallet.getKeystores().add(keystore);
        wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, ScriptType.P2PKH, wallet.getKeystores(), 1));
        wallet.getNode(KeyPurpose.RECEIVE).fillToIndex(wallet, 1);

        return wallet;
    }
}
