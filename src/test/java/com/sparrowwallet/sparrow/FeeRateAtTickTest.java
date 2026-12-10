package com.sparrowwallet.sparrow;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The Send tab's fee slider was sized for a range of 15 rates, then Dogecoin connected and the range had 14. The next
 * layout asked for the label of tick 14 and threw "Index 14 out of bounds for length 14" on the UI thread.
 */
public class FeeRateAtTickTest {
    private static final List<Double> RANGE = List.of(1d, 2d, 4d, 8d);

    @Test
    public void aTickWithinTheRangeIsItsRate() {
        assertEquals(1d, AppServices.feeRateAtTick(RANGE, 0));
        assertEquals(4d, AppServices.feeRateAtTick(RANGE, 2.9));
        assertEquals(8d, AppServices.feeRateAtTick(RANGE, 3));
    }

    @Test
    public void aTickLeftOverFromALongerRangeIsTheLastRate() {
        assertEquals(8d, AppServices.feeRateAtTick(RANGE, 4));
        assertEquals(8d, AppServices.feeRateAtTick(RANGE, 14));
    }

    @Test
    public void aTickBelowTheRangeIsTheFirstRate() {
        assertEquals(1d, AppServices.feeRateAtTick(RANGE, -1));
    }
}
