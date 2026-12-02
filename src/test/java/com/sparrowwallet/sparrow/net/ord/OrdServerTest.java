package com.sparrowwallet.sparrow.net.ord;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Network;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class OrdServerTest {
    @Test
    public void offResolvesToNull() {
        Assertions.assertNull(OrdServer.resolveUrl(InscriptionServerMode.BUILT_IN, "http://127.0.0.1:8085", Network.MAINNET));
    }

    @Test
    public void publicOnMainnetIsOrdLiteverse() {
        Assertions.assertEquals("https://ordliteverse.com", OrdServer.resolveUrl(InscriptionServerMode.PUBLIC, null, Network.MAINNET));
    }

    @Test
    public void publicOnRegtestIsNull() {
        Assertions.assertNull(OrdServer.resolveUrl(InscriptionServerMode.PUBLIC, null, Network.REGTEST));
    }

    @Test
    public void customTrimsTrailingSlash() {
        Assertions.assertEquals("http://127.0.0.1:8085", OrdServer.resolveUrl(InscriptionServerMode.CUSTOM, "http://127.0.0.1:8085/", Network.REGTEST));
    }

    /** Choosing Custom without a usable URL stores no URL, so checks stop rather than staying on the previous server. */
    @Test
    public void customWithoutUsableUrlSavesBlank() {
        Assertions.assertEquals("", OrdServer.customUrlToSave("", Network.MAINNET));
        Assertions.assertEquals("", OrdServer.customUrlToSave("ftp://x", Network.MAINNET));
        Assertions.assertEquals("http://127.0.0.1:8085", OrdServer.customUrlToSave(" http://127.0.0.1:8085/ ", Network.MAINNET));
        //A blank stored URL does not resolve; Config.getInscriptionServerUrl turns that into no server, so nothing is asked
        Assertions.assertThrows(IllegalArgumentException.class, () -> OrdServer.resolveUrl(InscriptionServerMode.CUSTOM, OrdServer.customUrlToSave("", Network.MAINNET), Network.MAINNET));
    }

    /** Bellscoin, Dogecoin and Pepecoin use Nintondo's indexer, which follows inscriptions as they move. */
    @Test
    public void publicServerPerCoin() {
        Assertions.assertEquals("https://ordliteverse.com", OrdServer.publicUrl(Coin.LITECOIN, Network.MAINNET));
        Assertions.assertEquals("https://bells-mainnet-api.nintondo.io", OrdServer.publicUrl(Coin.BELLSCOIN, Network.MAINNET));
        Assertions.assertEquals("https://bells-testnet-api.nintondo.io", OrdServer.publicUrl(Coin.BELLSCOIN, Network.TESTNET));
        Assertions.assertEquals("https://doge-mainnet-api.nintondo.io", OrdServer.publicUrl(Coin.DOGECOIN, Network.MAINNET));
        Assertions.assertEquals("https://pepe-mainnet-api.nintondo.io", OrdServer.publicUrl(Coin.PEPECOIN, Network.MAINNET));
        Assertions.assertEquals("https://pepe-testnet-api.nintondo.io", OrdServer.publicUrl(Coin.PEPECOIN, Network.TESTNET));
        Assertions.assertNull(OrdServer.publicUrl(Coin.LITECOIN, Network.TESTNET));
        Assertions.assertNull(OrdServer.publicUrl(Coin.JUNKCOIN, Network.MAINNET));
        Assertions.assertNull(OrdServer.publicUrl(Coin.LUCKYCOIN, Network.MAINNET));
        Assertions.assertNull(OrdServer.publicUrl(Coin.DINGOCOIN, Network.MAINNET));
        Assertions.assertEquals("https://doge-mainnet-api.nintondo.io", OrdServer.resolveUrl(InscriptionServerMode.PUBLIC, null, Coin.DOGECOIN, Network.MAINNET));
        Assertions.assertTrue(OrdServer.isNintondo("https://pepe-mainnet-api.nintondo.io"));
        Assertions.assertFalse(OrdServer.isNintondo("https://ordliteverse.com"));
    }

    private static final String ID = "3b6fb513db37f827cea7c89085a41605ed2776e42e71348156bec9739d3b6c64i0";

    /** Built-in asks no server, so the page is the coin's public explorer; a coin without one has no page to open. */
    @Test
    public void builtInOpensTheCoinsPublicExplorer() {
        Assertions.assertEquals("https://ordliteverse.com/inscription/" + ID, OrdServer.explorerUrl(null, false, Coin.LITECOIN, Network.MAINNET, ID));
        Assertions.assertEquals("https://nintondo.io/doge/inscriptions/" + ID, OrdServer.explorerUrl(null, false, Coin.DOGECOIN, Network.MAINNET, ID));
        Assertions.assertNull(OrdServer.explorerUrl(null, false, Coin.JUNKCOIN, Network.MAINNET, ID));
        Assertions.assertNull(OrdServer.explorerUrl(null, false, Coin.LITECOIN, Network.REGTEST, ID));
    }

    /** Your own server serves the page itself, unless it takes an access key: a browser has no way to send one. */
    @Test
    public void ownServerOpensItsOwnPageUnlessItTakesAnAccessKey() {
        Assertions.assertEquals("https://ord.example/inscription/" + ID, OrdServer.explorerUrl("https://ord.example", false, Coin.LITECOIN, Network.MAINNET, ID));
        Assertions.assertEquals("https://ordliteverse.com/inscription/" + ID, OrdServer.explorerUrl("https://ord.example", true, Coin.LITECOIN, Network.MAINNET, ID));
        Assertions.assertNull(OrdServer.explorerUrl("https://ord.example", true, Coin.JUNKCOIN, Network.MAINNET, ID));
    }

    @Test
    public void customRejectsOtherSchemes() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> OrdServer.resolveUrl(InscriptionServerMode.CUSTOM, "ftp://x", Network.MAINNET));
        Assertions.assertThrows(IllegalArgumentException.class, () -> OrdServer.resolveUrl(InscriptionServerMode.CUSTOM, "", Network.MAINNET));
    }
}
