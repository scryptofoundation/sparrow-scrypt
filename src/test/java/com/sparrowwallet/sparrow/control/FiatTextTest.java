package com.sparrowwallet.sparrow.control;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.sparrow.CurrencyRate;
import com.sparrowwallet.sparrow.UnitFormat;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Currency;

/**
 * How a fiat value and the rate behind it are worded, beside an amount on a wallet's views and on a transaction's.
 */
public class FiatTextTest {
    private static final Currency USD = Currency.getInstance("USD");
    private static final String SYMBOL = USD.getSymbol();

    @Test
    public void aValueIsTheAmountAtTheRate() {
        //Five coins at a quarter each
        Assertions.assertEquals(SYMBOL + " 1.25", FiatText.value(UnitFormat.DOT, USD, 0.25, 500_000_000L));
        Assertions.assertEquals(SYMBOL + " 1,250.00", FiatText.value(UnitFormat.DOT, USD, 250.0, 500_000_000L));
        Assertions.assertEquals(SYMBOL + " 0.00", FiatText.value(UnitFormat.DOT, USD, 100.0, 0L));
    }

    @Test
    public void aValueUnderTheSmallestShownIsSaidToBeUnderIt() {
        //A fee of 2,355 lits at 100 to the coin is under a quarter of a cent: shown as 0.00 it would read as a fee of nothing
        Assertions.assertEquals("< " + SYMBOL + " 0.01", FiatText.value(UnitFormat.DOT, USD, 100.0, 2_355L));
        //What rounds up to a cent is shown as a cent
        Assertions.assertEquals(SYMBOL + " 0.01", FiatText.value(UnitFormat.DOT, USD, 100.0, 6_000L));
        Assertions.assertEquals("< " + SYMBOL + " 0,01", FiatText.value(UnitFormat.COMMA, USD, 100.0, 2_355L));
    }

    @Test
    public void theRateNamesTheCoinItIsOf() {
        //It read "1 LTC" for every coin
        Assertions.assertEquals("1 DOGE = " + SYMBOL + " 0.25", FiatText.rate(UnitFormat.DOT, USD, 0.25, Coin.DOGECOIN));
        Assertions.assertEquals("1 LTC = " + SYMBOL + " 100.00", FiatText.rate(UnitFormat.DOT, USD, 100.0, Coin.LITECOIN));
    }

    @Test
    public void theRateOfACoinWorthLessThanACentIsNotShownAsNothing() {
        Assertions.assertEquals("1 PEP = " + SYMBOL + " 0.00012346", FiatText.rate(UnitFormat.DOT, USD, 0.000123456, Coin.PEPECOIN));
    }

    @Test
    public void aValueBesideAnAmountIsGivenOnlyWhereARateIsKnown() {
        Assertions.assertNull(FiatText.valueOrNull(UnitFormat.DOT, null, 20_000L));
        Assertions.assertNull(FiatText.valueOrNull(UnitFormat.DOT, new CurrencyRate(USD, null), 20_000L));
        Assertions.assertNull(FiatText.valueOrNull(UnitFormat.DOT, new CurrencyRate(USD, 0.0), 20_000L));
        Assertions.assertEquals(SYMBOL + " 0.02", FiatText.valueOrNull(UnitFormat.DOT, new CurrencyRate(USD, 100.0), 20_000L));
        //An amount that is not known is not given a value
        Assertions.assertNull(FiatText.valueOrNull(UnitFormat.DOT, new CurrencyRate(USD, 100.0), -1L));
    }

    @Test
    public void anAmountInALineOfTextIsFollowedByItsValueWhereThereIsOne() {
        //As under a transaction's diagram: "Pay 0.0002 LTC ($ 0.02) to ..."
        Assertions.assertEquals("0.0002 LTC (" + SYMBOL + " 0.02)", FiatText.beside("0.0002 LTC", SYMBOL + " 0.02"));
        Assertions.assertEquals("0.0002 LTC", FiatText.beside("0.0002 LTC", null));
    }

    @Test
    public void aFeesShareOfTheAmountIsFollowedByItsValueWhereThereIsOne() {
        //As under a transaction's diagram: "Fee of 0.00002355 LTC (11.77%, < $ 0.01)"
        Assertions.assertEquals("11.77%, < " + SYMBOL + " 0.01", FiatText.feeDetail("11.77", "< " + SYMBOL + " 0.01"));
        Assertions.assertEquals("11.77%", FiatText.feeDetail("11.77", null));
    }

    @Test
    public void anAmountWithNoFormatGivenUsesTheDotFormat() {
        Assertions.assertEquals(SYMBOL + " 1.25", FiatText.value(null, USD, 0.25, 500_000_000L));
    }
}
