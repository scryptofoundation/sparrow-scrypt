package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.Coin;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class PublicServerOrderTest {
    /**
     * The first server of a coin is its default (Config.getPublicElectrumServer). peppool.space answers 15 requests a
     * minute, which kept a Pepecoin wallet loading for minutes; Nintondo's API showed no limit, so it comes first.
     */
    @Test
    public void pepecoinMainnetReadsNintondoFirst() {
        List<String> urls = Arrays.stream(PublicElectrumServer.values())
                .filter(s -> s.getCoin() == Coin.PEPECOIN && s.getNetwork() == Network.MAINNET)
                .map(PublicElectrumServer::getUrl).toList();
        assertEquals(List.of("https://pepe-mainnet-api.nintondo.io", "https://peppool.space/api"), urls);
    }
}
