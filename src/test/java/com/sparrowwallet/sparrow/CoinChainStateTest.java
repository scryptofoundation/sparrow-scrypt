package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.sparrow.net.MempoolRateSize;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One app holds wallets of several coins. What a server says about its chain (the tip, the minimum relay fee rate, the mempool) is kept under
 * that chain's coin, and a coin that has been told nothing has nothing: it is never answered with another coin's value.
 */
public class CoinChainStateTest {
    private static final Set<MempoolRateSize> RATE_SIZES = Set.of(new MempoolRateSize(2d, 1000L));

    @Test
    public void aTipBelongsToItsCoinAlone() {
        CoinChainState state = new CoinChainState();
        ChainTip dogecoin = new ChainTip(5_900_000, null);
        ChainTip luckycoin = new ChainTip(276_400, null);
        state.setTip(Coin.DOGECOIN, dogecoin);
        state.setTip(Coin.LUCKYCOIN, luckycoin);

        assertSame(dogecoin, state.getTip(Coin.DOGECOIN));
        assertEquals(5_900_000, state.getHeight(Coin.DOGECOIN));
        assertSame(luckycoin, state.getTip(Coin.LUCKYCOIN));
        assertEquals(276_400, state.getHeight(Coin.LUCKYCOIN));

        //Dingocoin shares Dogecoin's genesis block and is still another chain, with no tip of its own yet
        assertNull(state.getTip(Coin.DINGOCOIN));
        assertNull(state.getHeight(Coin.DINGOCOIN));
        assertNull(state.getHeight(Coin.LITECOIN));
    }

    @Test
    public void aNewTipReplacesOnlyItsOwnCoins() {
        CoinChainState state = new CoinChainState();
        state.setTip(Coin.LITECOIN, new ChainTip(2_900_000, null));
        state.setTip(Coin.DOGECOIN, new ChainTip(5_900_000, null));
        state.setTip(Coin.DOGECOIN, new ChainTip(5_900_001, null));

        assertEquals(2_900_000, state.getHeight(Coin.LITECOIN));
        assertEquals(5_900_001, state.getHeight(Coin.DOGECOIN));
    }

    @Test
    public void aNullTipForgetsTheCoinsTipAndNoOther() {
        CoinChainState state = new CoinChainState();
        state.setTip(Coin.LITECOIN, new ChainTip(2_900_000, null));
        state.setTip(Coin.DOGECOIN, new ChainTip(5_900_000, null));
        state.setTip(Coin.DOGECOIN, null);

        assertNull(state.getTip(Coin.DOGECOIN));
        assertEquals(2_900_000, state.getHeight(Coin.LITECOIN));
    }

    @Test
    public void noCoinHasNoTipAndKeepsNone() {
        CoinChainState state = new CoinChainState();
        state.setTip(Coin.LITECOIN, new ChainTip(2_900_000, null));
        state.setTip(null, new ChainTip(1, null));
        state.setMinimumRelayFeeRate(null, 5d);
        state.setServerMinimumRelayFeeRate(null, 5d);
        state.addMempoolRateSizes(null, RATE_SIZES);

        assertNull(state.getTip(null));
        assertNull(state.getHeight(null));
        assertNull(state.getMinimumRelayFeeRate(null));
        assertNull(state.getServerMinimumRelayFeeRate(null));
        assertTrue(state.getMempoolHistogram(null).isEmpty());
        assertEquals(2_900_000, state.getHeight(Coin.LITECOIN));
    }

    @Test
    public void relayFeeRatesAreKeptPerCoin() {
        CoinChainState state = new CoinChainState();
        state.setMinimumRelayFeeRate(Coin.LITECOIN, 1d);
        state.setServerMinimumRelayFeeRate(Coin.LITECOIN, 1d);
        state.setMinimumRelayFeeRate(Coin.DOGECOIN, 1000d);
        state.setServerMinimumRelayFeeRate(Coin.DOGECOIN, 1000d);

        assertEquals(1d, state.getMinimumRelayFeeRate(Coin.LITECOIN));
        assertEquals(1000d, state.getMinimumRelayFeeRate(Coin.DOGECOIN));
        assertEquals(1000d, state.getServerMinimumRelayFeeRate(Coin.DOGECOIN));
        assertNull(state.getMinimumRelayFeeRate(Coin.PEPECOIN));
        assertNull(state.getServerMinimumRelayFeeRate(Coin.PEPECOIN));

        //A server that reports no rate leaves none, not the one before
        state.setServerMinimumRelayFeeRate(Coin.DOGECOIN, null);
        assertNull(state.getServerMinimumRelayFeeRate(Coin.DOGECOIN));
        assertEquals(1d, state.getServerMinimumRelayFeeRate(Coin.LITECOIN));
    }

    @Test
    public void aMempoolIsAddedToItsCoinsHistogramAlone() {
        CoinChainState state = new CoinChainState();
        state.addMempoolRateSizes(Coin.LITECOIN, RATE_SIZES, LocalDateTime.of(2026, 12, 10, 12, 30, 20));

        //The first report also fills the minute before it, so the chart has a line to draw
        assertEquals(2, state.getMempoolHistogram(Coin.LITECOIN).size());
        assertSame(RATE_SIZES, state.getMempoolHistogram(Coin.LITECOIN).lastEntry().getValue());
        assertTrue(state.getMempoolHistogram(Coin.DOGECOIN).isEmpty());

        //The histogram of a coin is one object, as the chart reads it again after each update, and each coin has its own
        assertSame(state.getMempoolHistogram(Coin.DOGECOIN), state.getMempoolHistogram(Coin.DOGECOIN));
        assertNotSame(state.getMempoolHistogram(Coin.LITECOIN), state.getMempoolHistogram(Coin.DOGECOIN));
    }

    @Test
    public void anEmptyMempoolReportAddsNothing() {
        CoinChainState state = new CoinChainState();
        state.addMempoolRateSizes(Coin.LITECOIN, Set.of());
        state.addMempoolRateSizes(Coin.LITECOIN, null);

        assertTrue(state.getMempoolHistogram(Coin.LITECOIN).isEmpty());
    }
}
