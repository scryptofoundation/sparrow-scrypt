package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.sparrow.BlockSummary;

import java.util.Map;

public class BlockSummaryEvent {
    private final Map<Integer, BlockSummary> blockSummaryMap;
    private final Double nextBlockMedianFeeRate;
    private final Coin coin;

    public BlockSummaryEvent(Map<Integer, BlockSummary> blockSummaryMap, Double nextBlockMedianFeeRate, Coin coin) {
        this.blockSummaryMap = blockSummaryMap;
        this.nextBlockMedianFeeRate = nextBlockMedianFeeRate;
        this.coin = coin;
    }

    public Map<Integer, BlockSummary> getBlockSummaryMap() {
        return blockSummaryMap;
    }

    public Double getNextBlockMedianFeeRate() {
        return nextBlockMedianFeeRate;
    }

    /** The coin whose blocks these are: the coin of the task that fetched them. */
    public Coin getCoin() {
        return coin;
    }
}
