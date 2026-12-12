package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.sparrow.net.MempoolRateSize;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What a server has said about its chain, kept per coin: the announced tip, the minimum relay fee rates and the mempool histogram. One app holds
 * wallets of several coins, and a height or a fee rate of one chain means nothing on another, so nothing here is ever answered from another
 * coin's entry. A coin no server has reported on, and a null coin, have no tip and no rates.
 * <p>
 * What is known of a coin is kept when its connection closes, as the single values were before: a wallet goes on showing confirmations against
 * the tip its chain last announced.
 */
public class CoinChainState {
    private final Map<Coin, ChainTip> tips = new ConcurrentHashMap<>();

    //The minimum relay fee rate in use for a coin, which is its server's unless the configuration holds one
    private final Map<Coin, Double> minimumRelayFeeRates = new ConcurrentHashMap<>();

    //The minimum relay fee rate the coin's server reported, whatever the configuration says
    private final Map<Coin, Double> serverMinimumRelayFeeRates = new ConcurrentHashMap<>();

    //Each histogram is written and read on the application thread, as the single one was
    private final Map<Coin, TreeMap<Date, Set<MempoolRateSize>>> mempoolHistograms = new ConcurrentHashMap<>();

    /** The tip the coin's server last announced, or null where none has. */
    public ChainTip getTip(Coin coin) {
        return coin == null ? null : tips.get(coin);
    }

    /** Sets the tip of the coin's chain. A null tip forgets it, and a tip for no coin is not kept: there is no chain to file it under. */
    public void setTip(Coin coin, ChainTip tip) {
        if(coin == null) {
            return;
        }

        if(tip == null) {
            tips.remove(coin);
        } else {
            tips.put(coin, tip);
        }
    }

    public Integer getHeight(Coin coin) {
        ChainTip tip = getTip(coin);
        return tip == null ? null : tip.height();
    }

    /** The minimum relay fee rate in use for the coin, or null where its server has not reported one. */
    public Double getMinimumRelayFeeRate(Coin coin) {
        return coin == null ? null : minimumRelayFeeRates.get(coin);
    }

    public void setMinimumRelayFeeRate(Coin coin, Double minimumRelayFeeRate) {
        set(minimumRelayFeeRates, coin, minimumRelayFeeRate);
    }

    /** The minimum relay fee rate the coin's server reported, or null where it has reported none. */
    public Double getServerMinimumRelayFeeRate(Coin coin) {
        return coin == null ? null : serverMinimumRelayFeeRates.get(coin);
    }

    public void setServerMinimumRelayFeeRate(Coin coin, Double serverMinimumRelayFeeRate) {
        set(serverMinimumRelayFeeRates, coin, serverMinimumRelayFeeRate);
    }

    private static void set(Map<Coin, Double> rates, Coin coin, Double rate) {
        if(coin == null) {
            return;
        }

        if(rate == null) {
            rates.remove(coin);
        } else {
            rates.put(coin, rate);
        }
    }

    /**
     * The mempool histogram of the coin, empty where its server has reported no mempool. Never null, and never another coin's: for no coin it is
     * an empty histogram that is not kept.
     */
    public TreeMap<Date, Set<MempoolRateSize>> getMempoolHistogram(Coin coin) {
        return coin == null ? new TreeMap<>() : mempoolHistograms.computeIfAbsent(coin, c -> new TreeMap<>());
    }

    public void addMempoolRateSizes(Coin coin, Set<MempoolRateSize> rateSizes) {
        addMempoolRateSizes(coin, rateSizes, LocalDateTime.now());
    }

    void addMempoolRateSizes(Coin coin, Set<MempoolRateSize> rateSizes, LocalDateTime now) {
        if(coin == null || rateSizes == null || rateSizes.isEmpty()) {
            return;
        }

        TreeMap<Date, Set<MempoolRateSize>> mempoolHistogram = getMempoolHistogram(coin);
        LocalDateTime dateMinute = now.truncatedTo(ChronoUnit.MINUTES);
        if(mempoolHistogram.isEmpty()) {
            mempoolHistogram.put(Date.from(dateMinute.minusMinutes(1).atZone(ZoneId.systemDefault()).toInstant()), rateSizes);
        }

        mempoolHistogram.put(Date.from(dateMinute.atZone(ZoneId.systemDefault()).toInstant()), rateSizes);

        Date yesterday = Date.from(now.minusDays(1).atZone(ZoneId.systemDefault()).toInstant());
        mempoolHistogram.keySet().removeIf(date -> date.before(yesterday));

        ZonedDateTime twoHoursAgo = now.minusHours(2).atZone(ZoneId.systemDefault());
        mempoolHistogram.keySet().removeIf(date -> {
            ZonedDateTime dateTime = date.toInstant().atZone(ZoneId.systemDefault());
            return dateTime.isBefore(twoHoursAgo) && (dateTime.getMinute() % 10 != 0);
        });
    }
}
