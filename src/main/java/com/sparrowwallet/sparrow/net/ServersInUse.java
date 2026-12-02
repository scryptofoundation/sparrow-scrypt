package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.evm.LitVmNetwork;
import com.sparrowwallet.sparrow.net.ord.InscriptionServerMode;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Which server each feature of a coin asks, as the settings stand: the plain answer to "who does this app talk to".
 * It lists what the settings decide. A payment to a name or a payjoin link also contacts the server that link names.
 */
public final class ServersInUse {
    public record Row(String feature, String server) {}

    static final String WALLET_SERVER = "The wallet server";
    static final String NONE = "None";

    private ServersInUse() {
    }

    /**
     * @param walletHost the host of the server set for wallet history and sending, or null when none is set
     * @param inscriptionsUrl the inscriptions server asked (public or your own), or null when checks are built-in
     * @param feeRates the fee rates source's name when it is an external one in use on this chain, or null
     * @param exchangeRates the exchange rates source's name, or null when rates are off
     * @param blockExplorerHost the block explorer transactions are opened in, or null when off
     */
    public static List<Row> rows(Coin coin, Network network, String walletHost, ServerType walletServerType, String inscriptionsUrl, InscriptionServerMode inscriptionsMode,
                                 String feeRates, String exchangeRates, String blockExplorerHost, boolean proxy) {
        List<Row> rows = new ArrayList<>();
        String kind = walletServerType == ServerType.PUBLIC_ELECTRUM_SERVER ? "public server" : walletServerType == ServerType.BITCOIN_CORE ? "your own node" : "your own server";
        rows.add(new Row("Wallet history and sending", walletHost == null ? NONE + " set" : walletHost + " (" + kind + ")"));
        rows.add(new Row("Inscriptions and runes", inscriptionsUrl == null ? "No server: checked on-chain through the wallet server"
                : host(inscriptionsUrl) + (inscriptionsMode == InscriptionServerMode.PUBLIC ? " (public indexer)" : " (your own indexer)")));
        rows.add(new Row("Fee rates", feeRates == null ? WALLET_SERVER : feeRates));
        rows.add(new Row("Exchange rates", exchangeRates == null ? NONE : exchangeRates));
        if(coin.isMwebSupported()) {
            rows.add(new Row("Private (MWEB) coins", coin.getCapitalizedName() + " network peers, read by the app's own MWEB client"));
        }
        if(coin == Coin.LITECOIN && network != Network.MAINNET) {
            Set<String> hosts = new LinkedHashSet<>();
            for(LitVmNetwork litVm : LitVmNetwork.values()) {
                hosts.add(host(litVm.getRpcUrl()));
                hosts.add(host(litVm.getExplorerUrl()));
            }
            hosts.add("sourcify.dev");
            rows.add(new Row("LitVM, its bridges and tokens (test mode)", String.join(", ", hosts)));
        }
        rows.add(new Row("Block explorer links", blockExplorerHost == null ? NONE : blockExplorerHost + " (opens in your browser)"));
        if(proxy) {
            rows.add(new Row("Route", "Through the proxy or Tor you have set"));
        }
        return rows;
    }

    /** One line a feature, for a dialog. */
    public static String text(List<Row> rows) {
        StringBuilder text = new StringBuilder();
        for(Row row : rows) {
            text.append(row.feature()).append(": ").append(row.server()).append("\n");
        }
        return text.append("\nPaying to a name or a payjoin link also contacts the server that link names.").toString();
    }

    private static String host(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? url : host;
        } catch(IllegalArgumentException e) {
            return url;
        }
    }
}
