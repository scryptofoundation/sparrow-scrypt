package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The app's block height is the height of one coin's chain. Code acting for a wallet asks for its wallet's coin and gets that chain's tip or
 * none. A caller that names no coin gets the coin its thread is scoped to, or the focused coin, which is what the interface shows.
 */
public class CoinTipAccessTest {
    private final Map<Coin, ChainTip> previousTips = new EnumMap<>(Coin.class);

    @BeforeEach
    public void setUp() {
        for(Coin coin : Coin.values()) {
            ChainTip tip = AppServices.getAnnouncedTip(coin);
            if(tip != null) {
                previousTips.put(coin, tip);
            }
            AppServices.setAnnouncedTip(coin, null);
        }
    }

    @AfterEach
    public void tearDown() {
        for(Coin coin : Coin.values()) {
            AppServices.setAnnouncedTip(coin, previousTips.get(coin));
        }
    }

    @Test
    public void aCoinWithNoKnownTipHasNoHeight() {
        AppServices.setAnnouncedTip(Coin.DOGECOIN, new ChainTip(5_900_000, null));

        assertEquals(5_900_000, AppServices.getCurrentBlockHeight(Coin.DOGECOIN));
        for(Coin coin : Coin.values()) {
            if(coin != Coin.DOGECOIN) {
                assertNull(AppServices.getCurrentBlockHeight(coin), coin.getName());
                assertNull(AppServices.getAnnouncedTip(coin), coin.getName());
                assertNull(AppServices.getLatestBlockHeader(coin), coin.getName());
            }
        }
        assertNull(AppServices.getCurrentBlockHeight(null));
    }

    @Test
    public void aCallerNamingNoCoinGetsTheCoinItsThreadIsScopedTo() {
        ChainTip dogecoin = new ChainTip(5_900_000, null);
        ChainTip luckycoin = new ChainTip(276_400, null);
        AppServices.setAnnouncedTip(Coin.DOGECOIN, dogecoin);
        AppServices.setAnnouncedTip(Coin.LUCKYCOIN, luckycoin);

        Coin previous = Coin.beginScope(Coin.LUCKYCOIN);
        try {
            assertSame(luckycoin, AppServices.getAnnouncedTip());
            assertEquals(276_400, AppServices.getCurrentBlockHeight());
        } finally {
            Coin.endScope(previous);
        }

        previous = Coin.beginScope(Coin.DOGECOIN);
        try {
            assertSame(dogecoin, AppServices.getAnnouncedTip());
            assertEquals(5_900_000, AppServices.getCurrentBlockHeight());
        } finally {
            Coin.endScope(previous);
        }

        //A scope with no tip of its own has none, though two other coins have
        previous = Coin.beginScope(Coin.BELLSCOIN);
        try {
            assertNull(AppServices.getAnnouncedTip());
            assertNull(AppServices.getCurrentBlockHeight());
        } finally {
            Coin.endScope(previous);
        }
    }

    @Test
    public void aTipSetWithoutACoinIsTheOneReadWithoutACoin() {
        ChainTip tip = new ChainTip(123_456, null);
        Coin previous = Coin.beginScope(Coin.JUNKCOIN);
        try {
            AppServices.setAnnouncedTip(tip);
            assertSame(tip, AppServices.getAnnouncedTip());
            assertSame(tip, AppServices.getAnnouncedTip(Coin.JUNKCOIN));
            assertNull(AppServices.getAnnouncedTip(Coin.LUCKYCOIN));

            AppServices.setAnnouncedTip(null);
            assertNull(AppServices.getAnnouncedTip());
        } finally {
            Coin.endScope(previous);
        }
    }

    @Test
    public void noCoinHasNoServerRateAndAnEmptyHistogram() {
        assertNull(AppServices.getServerMinimumRelayFeeRate(null));
        assertTrue(AppServices.getMempoolHistogram(null).isEmpty());
        assertNull(AppServices.getLatestBlockHeader(null));
    }
}
