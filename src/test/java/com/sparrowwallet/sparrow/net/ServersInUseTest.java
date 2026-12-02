package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.sparrow.net.ord.InscriptionServerMode;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public class ServersInUseTest {
    private static Map<String, String> byFeature(List<ServersInUse.Row> rows) {
        return rows.stream().collect(Collectors.toMap(ServersInUse.Row::feature, ServersInUse.Row::server));
    }

    @Test
    public void litecoinOnItsDefaults() {
        List<ServersInUse.Row> rows = ServersInUse.rows(Coin.LITECOIN, Network.MAINNET, "electrum.ltc.xurious.com", ServerType.PUBLIC_ELECTRUM_SERVER,
                "https://ordliteverse.com", InscriptionServerMode.PUBLIC, "litecoinspace.org", "Coingecko", "litecoinspace.org", false);
        Map<String, String> servers = byFeature(rows);
        Assertions.assertEquals("electrum.ltc.xurious.com (public server)", servers.get("Wallet history and sending"));
        Assertions.assertEquals("ordliteverse.com (public indexer)", servers.get("Inscriptions and runes"));
        Assertions.assertEquals("litecoinspace.org", servers.get("Fee rates"));
        Assertions.assertEquals("Coingecko", servers.get("Exchange rates"));
        Assertions.assertEquals("Litecoin network peers, read by the app's own MWEB client", servers.get("Private (MWEB) coins"));
        Assertions.assertEquals("litecoinspace.org (opens in your browser)", servers.get("Block explorer links"));
        Assertions.assertFalse(servers.containsKey("Route"));
        Assertions.assertTrue(servers.keySet().stream().noneMatch(feature -> feature.startsWith("LitVM")), "LitVM is test mode only");
        Assertions.assertEquals("Wallet history and sending", rows.getFirst().feature());
    }

    @Test
    public void builtInChecksAndYourOwnServersAskNoOneElse() {
        Map<String, String> servers = byFeature(ServersInUse.rows(Coin.DOGECOIN, Network.MAINNET, "127.0.0.1", ServerType.ELECTRUM_SERVER,
                null, InscriptionServerMode.BUILT_IN, null, null, null, true));
        Assertions.assertEquals("127.0.0.1 (your own server)", servers.get("Wallet history and sending"));
        Assertions.assertEquals("No server: checked on-chain through the wallet server", servers.get("Inscriptions and runes"));
        Assertions.assertEquals("The wallet server", servers.get("Fee rates"));
        Assertions.assertEquals("None", servers.get("Exchange rates"));
        Assertions.assertEquals("None", servers.get("Block explorer links"));
        Assertions.assertEquals("Through the proxy or Tor you have set", servers.get("Route"));
        Assertions.assertFalse(servers.containsKey("Private (MWEB) coins"), "Dogecoin has no MWEB");

        servers = byFeature(ServersInUse.rows(Coin.LITECOIN, Network.MAINNET, null, ServerType.BITCOIN_CORE,
                "https://ltc-ord.example:8443/", InscriptionServerMode.CUSTOM, null, null, null, false));
        Assertions.assertEquals("None set", servers.get("Wallet history and sending"));
        Assertions.assertEquals("ltc-ord.example (your own indexer)", servers.get("Inscriptions and runes"));
    }

    @Test
    public void litVmIsListedInTestMode() {
        Map<String, String> servers = byFeature(ServersInUse.rows(Coin.LITECOIN, Network.TESTNET, "electrum-ltc.bysh.me", ServerType.PUBLIC_ELECTRUM_SERVER,
                null, InscriptionServerMode.BUILT_IN, null, null, null, false));
        String litVm = servers.get("LitVM, its bridges and tokens (test mode)");
        Assertions.assertNotNull(litVm);
        Assertions.assertTrue(litVm.contains("rpc.testnet.liteforge.zeeve.net") && litVm.contains("sourcify.dev"), litVm);
        Assertions.assertFalse(byFeature(ServersInUse.rows(Coin.PEPECOIN, Network.TESTNET, "pepe-testnet-api.nintondo.io", ServerType.PUBLIC_ELECTRUM_SERVER,
                null, InscriptionServerMode.BUILT_IN, null, null, null, false)).keySet().stream().anyMatch(feature -> feature.startsWith("LitVM")));
    }

    @Test
    public void textIsOneLineAFeature() {
        String text = ServersInUse.text(List.of(new ServersInUse.Row("Fee rates", "The wallet server"), new ServersInUse.Row("Exchange rates", "None")));
        Assertions.assertTrue(text.startsWith("Fee rates: The wallet server\nExchange rates: None\n"), text);
    }
}
