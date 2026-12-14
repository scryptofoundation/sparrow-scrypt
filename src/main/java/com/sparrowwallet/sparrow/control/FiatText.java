package com.sparrowwallet.sparrow.control;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.protocol.Transaction;
import com.sparrowwallet.sparrow.CurrencyRate;
import com.sparrowwallet.sparrow.UnitFormat;

import java.math.BigDecimal;
import java.util.Currency;

/**
 * How a fiat value and the rate behind it are worded beside an amount of a coin. Kept apart from the label that shows them so that it can be
 * read without the interface running.
 */
public final class FiatText {
    private FiatText() {
    }

    /**
     * The fiat value of an amount at a rate, as "$ 1.25". An amount worth less than the smallest value shown is said to be under it: a fee of
     * a fraction of a cent, shown as 0.00, would read as no fee at all.
     */
    public static String value(UnitFormat unitFormat, Currency currency, double btcRate, long sats) {
        UnitFormat format = unitFormat == null ? UnitFormat.DOT : unitFormat;
        BigDecimal coins = BigDecimal.valueOf(sats).divide(BigDecimal.valueOf(Transaction.SATOSHIS_PER_BITCOIN));
        String shown = format.formatCurrencyValue(coins.multiply(BigDecimal.valueOf(btcRate)).doubleValue());
        if(sats > 0 && shown.equals(format.formatCurrencyValue(0.0))) {
            return "< " + currency.getSymbol() + " " + format.formatCurrencyValue(0.01);
        }

        return currency.getSymbol() + " " + shown;
    }

    /** The fiat value of an amount, or null where there is no rate to value it at or the amount is not known. */
    public static String valueOrNull(UnitFormat unitFormat, CurrencyRate currencyRate, long sats) {
        if(currencyRate == null || !currencyRate.isAvailable() || sats < 0) {
            return null;
        }

        return value(unitFormat, currencyRate.getCurrency(), currencyRate.getBtcRate(), sats);
    }

    /** An amount in a line of text with its fiat value after it, as "0.0002 LTC ($ 0.02)", or the amount alone where there is no value to give. */
    public static String beside(String amount, String fiatValue) {
        return fiatValue == null ? amount : amount + " (" + fiatValue + ")";
    }

    /** What follows a fee in a line of text: its share of the amount sent and, where there is one, its fiat value, as "11.77%, < $ 0.01". */
    public static String feeDetail(String percentage, String fiatValue) {
        return percentage + "%" + (fiatValue == null ? "" : ", " + fiatValue);
    }

    /** The rate a value was worked out at, as "1 DOGE = $ 0.25", with the places a coin worth under a cent needs. */
    public static String rate(UnitFormat unitFormat, Currency currency, double btcRate, Coin coin) {
        UnitFormat format = unitFormat == null ? UnitFormat.DOT : unitFormat;
        return "1 " + coin.getTicker() + " = " + currency.getSymbol() + " " + format.formatDecimalValue(btcRate, 2, 8);
    }
}
