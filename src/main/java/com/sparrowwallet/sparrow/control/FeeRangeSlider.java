package com.sparrowwallet.sparrow.control;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.protocol.Transaction;
import com.sparrowwallet.sparrow.AppServices;
import com.sparrowwallet.sparrow.UnitFormat;
import com.sparrowwallet.sparrow.io.Config;
import com.sparrowwallet.sparrow.net.FeeRatesSource;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Slider;
import javafx.util.StringConverter;

import java.util.*;
import java.util.stream.Collectors;

import static com.sparrowwallet.sparrow.AppServices.*;

public class FeeRangeSlider extends Slider {
    private static final double FEE_RATE_SCROLL_INCREMENT = 0.01;

    //The coin whose fee scale this slider shows: that of the wallet it sets a fee for. Null for the focused coin, which is what a slider made
    //without a coin showed, and is only right where the wallet it is for is the one in front
    private Coin coin;

    public FeeRangeSlider() {
        this(null);
    }

    public FeeRangeSlider(Coin coin) {
        super(0, feeRatesRange(coin).size() - 1, 0);
        this.coin = coin;
        setMajorTickUnit(1);
        setMinorTickCount(0);
        setSnapToTicks(false);
        setShowTickLabels(true);
        setShowTickMarks(true);
        setBlockIncrement(Math.log(1.02) / Math.log(2));
        updateAccessibleText();

        setLabelFormatter(new StringConverter<>() {
            @Override
            public String toString(Double object) {
                Double feeRate = AppServices.feeRateAtTick(longFeeRatesRange(), object);
                UnitFormat format = Config.get().getUnitFormat() == null ? UnitFormat.DOT : Config.get().getUnitFormat();
                if(isLongFeeRange() && feeRate >= 1000) {
                    return format.formatDecimalValue(feeRate / 1000, 0) + "k";
                }
                return feeRate > 0d && feeRate < Transaction.DEFAULT_MIN_RELAY_FEE ? format.formatDecimalValue(feeRate, 0, 3) : format.formatDecimalValue(feeRate, 0);
            }

            @Override
            public Double fromString(String string) {
                return null;
            }
        });

        updateTrackHighlight();

        valueProperty().addListener((observable, oldValue, newValue) -> {
            if(newValue != null) {
                updateMaxFeeRange(newValue.doubleValue());
            }
            updateAccessibleText();
        });

        setOnScroll(event -> {
            if(event.getDeltaY() != 0) {
                double newFeeRate = getFeeRate() + (event.getDeltaY() > 0 ? FEE_RATE_SCROLL_INCREMENT : -FEE_RATE_SCROLL_INCREMENT);
                if(newFeeRate < longFeeRatesRange().getFirst()) {
                    newFeeRate = longFeeRatesRange().getFirst();
                } else if(newFeeRate > longFeeRatesRange().getLast()) {
                    newFeeRate = longFeeRatesRange().getLast();
                }
                setFeeRate(newFeeRate);
            }
        });
    }

    /**
     * Sets the coin of the wallet this slider sets a fee for, for a slider the interface made without one. Called before a rate is set: the
     * range is sized again for the coin, from its short range.
     */
    public void setCoin(Coin coin) {
        this.coin = coin;
        setMax(feeRatesRange(coin).size() - 1);
        refreshTickLabels();
        updateTrackHighlight();
    }

    //The no argument accessors resolve the focused coin as they did before a slider could be given one
    private static List<Double> feeRatesRange(Coin coin) {
        return coin == null ? AppServices.getFeeRatesRange() : AppServices.getFeeRatesRange(coin);
    }

    private List<Double> longFeeRatesRange() {
        return coin == null ? AppServices.getLongFeeRatesRange() : AppServices.getLongFeeRatesRange(coin);
    }

    private Double minimumRelayFeeRate() {
        return coin == null ? AppServices.getMinimumRelayFeeRate() : AppServices.getMinimumRelayFeeRate(coin);
    }

    public double getFeeRate() {
        return getFeeRate(minimumRelayFeeRate());
    }

    public double getFeeRate(Double minRelayFeeRate) {
        if(minRelayFeeRate >= Transaction.DEFAULT_MIN_RELAY_FEE) {
            return Math.pow(2.0, getValue());
        }

        if(getValue() < 1.0d) {
            if(minRelayFeeRate == 0.0d) {
                return getValue();
            }
            return Math.pow(minRelayFeeRate, 1.0d - getValue());
        }

        return Math.pow(2.0, getValue() - 1.0d);
    }

    public void setFeeRate(double feeRate) {
        setFeeRate(feeRate, minimumRelayFeeRate());
    }

    public void setFeeRate(double feeRate, Double minRelayFeeRate) {
        double value = getValue(feeRate, minRelayFeeRate);
        updateMaxFeeRange(value);
        setValue(value);
    }

    private double getValue(double feeRate, Double minRelayFeeRate) {
        double value;

        if(minRelayFeeRate >= Transaction.DEFAULT_MIN_RELAY_FEE) {
            value = Math.log(feeRate) / Math.log(2);
        } else {
            if(feeRate < Transaction.DEFAULT_MIN_RELAY_FEE) {
                if(minRelayFeeRate == 0.0d) {
                    return feeRate;
                }
                value = 1.0d - (Math.log(feeRate) / Math.log(minRelayFeeRate));
            } else {
                value = (Math.log(feeRate) / Math.log(2.0)) + 1.0d;
            }
        }

        return value;
    }

    public void updateFeeRange(Double minRelayFeeRate, Double previousMinRelayFeeRate) {
        if(minRelayFeeRate != null && previousMinRelayFeeRate != null) {
            setFeeRate(getFeeRate(previousMinRelayFeeRate), minRelayFeeRate);
        }
        refreshTickLabels();
    }

    public void refreshTickLabels() {
        setMinorTickCount(1);
        setMinorTickCount(0);
        updateAccessibleText();
    }

    private void updateMaxFeeRange(double value) {
        if(value >= getMax() && !isLongFeeRange()) {
            if(minimumRelayFeeRate() < Transaction.DEFAULT_MIN_RELAY_FEE) {
                setMin(1.0d);
            }
            setMax(longFeeRatesRange().size() - 1);
            updateTrackHighlight();
        } else if(value == getMin() && isLongFeeRange()) {
            if(minimumRelayFeeRate() < Transaction.DEFAULT_MIN_RELAY_FEE) {
                setMin(0.0d);
            }
            setMax(feeRatesRange(coin).size() - 1);
            updateTrackHighlight();
        }
    }

    private void updateAccessibleText() {
        //Screen readers announce a slider's value as a percentage of its range, so the fee rate is given in the name
        UnitFormat format = Config.get().getUnitFormat() == null ? UnitFormat.DOT : Config.get().getUnitFormat();
        setAccessibleText("Fee rate " + format.getCurrencyFormat().format(getFeeRate()) + " " + com.sparrowwallet.drongo.BitcoinUnit.SATOSHIS.getLabel() + "/vB");
    }

    public boolean isLongFeeRange() {
        return getMax() > feeRatesRange(coin).size() - 1;
    }

    public void updateTrackHighlight() {
        addFeeRangeTrackHighlight(0);
    }

    private void addFeeRangeTrackHighlight(int count) {
        Platform.runLater(() -> {
            Node track = lookup(".track");
            if(track != null) {
                Map<Integer, Double> targetBlocksFeeRates = getTargetBlocksFeeRates();
                String highlight = "";
                if(targetBlocksFeeRates.get(Integer.MAX_VALUE) != null) {
                    highlight += "#a0a1a766 " + getPercentageOfFeeRange(targetBlocksFeeRates.get(Integer.MAX_VALUE)) + "%, ";
                }
                highlight += "#41a9c966 " + getPercentageOfFeeRange(targetBlocksFeeRates, FeeRatesSource.BLOCKS_IN_TWO_HOURS - 1) + "%, ";
                highlight += "#fba71b66 " + getPercentageOfFeeRange(targetBlocksFeeRates, FeeRatesSource.BLOCKS_IN_HOUR - 1) + "%, ";
                highlight += "#c8416466 " + getPercentageOfFeeRange(targetBlocksFeeRates, FeeRatesSource.BLOCKS_IN_HALF_HOUR - 1) + "%";

                track.setStyle("-fx-background-color: " +
                        "-fx-shadow-highlight-color, " +
                        "linear-gradient(to bottom, derive(-fx-text-box-border, -10%), -fx-text-box-border), " +
                        "linear-gradient(to bottom, derive(-fx-control-inner-background, -9%), derive(-fx-control-inner-background, 0%), derive(-fx-control-inner-background, -5%), derive(-fx-control-inner-background, -12%)), " +
                        "linear-gradient(to right, " + highlight + ")");
            } else if(count < 20) {
                addFeeRangeTrackHighlight(count+1);
            }
        });
    }

    private Map<Integer, Double> getTargetBlocksFeeRates() {
        Map<Integer, Double> retrievedFeeRates = coin == null ? AppServices.getTargetBlockFeeRates() : AppServices.getTargetBlockFeeRates(coin);
        if(retrievedFeeRates == null) {
            retrievedFeeRates = TARGET_BLOCKS_RANGE.stream().collect(Collectors.toMap(java.util.function.Function.identity(), v -> coin == null ? getFallbackFeeRate() : getFallbackFeeRate(coin),
                    (u, v) -> { throw new IllegalStateException("Duplicate target blocks"); },
                    LinkedHashMap::new));
        }

        return retrievedFeeRates;
    }

    private int getPercentageOfFeeRange(Map<Integer, Double> targetBlocksFeeRates, Integer minTargetBlocks) {
        List<Integer> rates = new ArrayList<>(targetBlocksFeeRates.keySet());
        Collections.reverse(rates);
        for(Integer targetBlocks : rates) {
            if(targetBlocks < minTargetBlocks) {
                return getPercentageOfFeeRange(targetBlocksFeeRates.get(targetBlocks));
            }
        }

        return 100;
    }

    private int getPercentageOfFeeRange(Double feeRate) {
        double index = getValue(feeRate, minimumRelayFeeRate());
        if(isLongFeeRange()) {
            index *= ((double)feeRatesRange(coin).size() / (longFeeRatesRange().size())) * 0.99;
        }
        return (int)Math.round(index * 10.0);
    }
}
