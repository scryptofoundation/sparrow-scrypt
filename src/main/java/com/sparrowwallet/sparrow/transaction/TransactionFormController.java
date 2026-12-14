package com.sparrowwallet.sparrow.transaction;

import com.google.common.eventbus.Subscribe;
import com.sparrowwallet.drongo.BitcoinUnit;
import com.sparrowwallet.drongo.address.Address;
import com.sparrowwallet.drongo.protocol.NonStandardScriptException;
import com.sparrowwallet.drongo.protocol.TransactionOutput;
import com.sparrowwallet.drongo.silentpayments.SilentPaymentAddress;
import com.sparrowwallet.sparrow.AppServices;
import com.sparrowwallet.sparrow.BaseController;
import com.sparrowwallet.sparrow.CurrencyRate;
import com.sparrowwallet.sparrow.EventManager;
import com.sparrowwallet.sparrow.TransactionTabData;
import com.sparrowwallet.sparrow.UnitFormat;
import com.sparrowwallet.sparrow.control.AddressLabelSkin;
import com.sparrowwallet.sparrow.control.CopyableCoinLabel;
import com.sparrowwallet.sparrow.control.FiatLabel;
import com.sparrowwallet.sparrow.event.ExchangeRatesUpdatedEvent;
import com.sparrowwallet.sparrow.event.FiatCurrencySelectedEvent;
import com.sparrowwallet.sparrow.event.HideAmountsStatusEvent;
import com.sparrowwallet.sparrow.event.TransactionTabsClosedEvent;
import com.sparrowwallet.sparrow.event.UnitFormatChangedEvent;
import com.sparrowwallet.sparrow.io.Config;
import com.sparrowwallet.sparrow.net.ExchangeSource;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.chart.PieChart;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public abstract class TransactionFormController extends BaseController implements com.sparrowwallet.sparrow.CoinScoped {
    private static final int MAX_PIE_SEGMENTS = 200;

    protected abstract TransactionForm getTransactionForm();

    //The views inside a transaction tab are of the coin the tab was opened for, as the tab's own controller is
    @Override
    public com.sparrowwallet.drongo.Coin getEventCoin() {
        TransactionForm transactionForm = getTransactionForm();
        return transactionForm == null || transactionForm.getTransactionData() == null ? null : transactionForm.getTransactionData().getCoin();
    }

    //The fiat labels of this view, each with the coin amount it values
    private final Map<FiatLabel, CopyableCoinLabel> fiatValues = new LinkedHashMap<>();

    /**
     * Shows beside a coin amount its fiat value, at the rate of the transaction's own coin, and keeps it in step with the amount, the rate
     * and the settings. Nothing is shown where no rate is known, the amount is not known, or no exchange source is set.
     */
    protected void showFiatValue(CopyableCoinLabel amount, FiatLabel fiat) {
        //Takes no room in the line while it has nothing to say
        fiat.managedProperty().bind(fiat.visibleProperty());
        fiat.visibleProperty().bind(fiat.textProperty().isNotEmpty());
        fiatValues.put(fiat, amount);
        amount.valueProperty().addListener((observable, oldValue, newValue) -> setFiatValue(fiat, newValue.longValue(), getFiatRate()));
        setFiatValue(fiat, amount.getValue(), getFiatRate());
    }

    //The coin whose rate values this view's amounts: the transaction's, or for a transaction of no coin the one the thread stands as
    private com.sparrowwallet.drongo.Coin getFiatCoin() {
        com.sparrowwallet.drongo.Coin coin = getEventCoin();
        return coin == null ? com.sparrowwallet.drongo.Coin.get() : coin;
    }

    private CurrencyRate getFiatRate() {
        return AppServices.getFiatCurrencyExchangeRate(getFiatCoin());
    }

    private static void setFiatValue(FiatLabel fiat, long value, CurrencyRate currencyRate) {
        if(currencyRate != null && currencyRate.isAvailable() && value >= 0 && Config.get().getExchangeSource() != ExchangeSource.NONE) {
            fiat.set(currencyRate, value);
        } else {
            fiat.setCurrency(null);
            fiat.setBtcRate(0.0);
        }
    }

    @Subscribe
    public void fiatRateUpdated(ExchangeRatesUpdatedEvent event) {
        //Only the rate of the transaction's own coin values its amounts
        if(event.getCoin() == getFiatCoin()) {
            fiatValues.forEach((fiat, amount) -> setFiatValue(fiat, amount.getValue(), event.getCurrencyRate()));
        }
    }

    @Subscribe
    public void fiatSourceChanged(FiatCurrencySelectedEvent event) {
        if(event.getExchangeSource() == ExchangeSource.NONE) {
            fiatValues.keySet().forEach(fiat -> {
                fiat.setCurrency(null);
                fiat.setBtcRate(0.0);
            });
        }
    }

    @Subscribe
    public void fiatFormatChanged(UnitFormatChangedEvent event) {
        fiatValues.keySet().forEach(fiat -> fiat.refresh(event.getUnitFormat()));
    }

    @Subscribe
    public void fiatAmountsHidden(HideAmountsStatusEvent event) {
        fiatValues.keySet().forEach(FiatLabel::refresh);
    }

    protected void addPieData(PieChart pie, List<TransactionOutput> outputs) {
        ObservableList<PieChart.Data> outputsPieData = FXCollections.observableArrayList();

        long totalAmt = 0;
        for(int i = 0; i < outputs.size(); i++) {
            TransactionOutput output = outputs.get(i);
            String name = getPieDataName(i, output);

            totalAmt += output.getValue();
            outputsPieData.add(new PieChart.Data(name, output.getValue()));
        }

        addPieData(pie, outputsPieData);
    }

    protected void updatePieData(PieChart pie, List<TransactionOutput> outputs) {
        //No data is set where there are too many outputs to show
        for(int i = 0; i < outputs.size() && i < pie.getData().size(); i++) {
            TransactionOutput output = outputs.get(i);
            String name = getPieDataName(i, output);
            pie.getData().get(i).setName(name);
            pie.getData().get(i).setPieValue(output.getValue());
        }

        refreshPieTooltips(pie);
        //Changing a name recreates the legend items
        Platform.runLater(() -> applyAddressLabelSkinToLegend(pie));
    }

    private String getPieDataName(int i, TransactionOutput output) {
        String name = "#" + i;
        Address address = getTransactionForm().getDisplayAddress(output);
        SilentPaymentAddress silentPaymentAddress = getTransactionForm().getSilentPaymentAddress(output);
        if(address != null) {
            name = name + " " + address.getAddress();
        } else if(silentPaymentAddress != null) {
            name = name + " " + silentPaymentAddress.toAbbreviatedString();
        } else {
            try {
                Address[] addresses = output.getScript().getToAddresses();
                name = name + " [" + addresses[0].getAddress() + ",...]";
            } catch(NonStandardScriptException e) {
                //ignore
            }
        }

        return name;
    }

    protected void addCoinbasePieData(PieChart pie, long value) {
        ObservableList<PieChart.Data> outputsPieData = FXCollections.observableList(List.of(new PieChart.Data("Coinbase", value)));
        addPieData(pie, outputsPieData);
    }

    private void addPieData(PieChart pie, ObservableList<PieChart.Data> outputsPieData) {
        if(outputsPieData.size() > MAX_PIE_SEGMENTS) {
            return;
        }

        pie.setData(outputsPieData);
        final double totalSum = getPieTotal(pie);
        pie.getData().forEach(data -> {
            Tooltip tooltip = new Tooltip(getPieTooltipText(data, totalSum));
            Tooltip.install(data.getNode(), tooltip);
            data.pieValueProperty().addListener((observable, oldValue, newValue) -> tooltip.setText(newValue + "%"));
        });

        Platform.runLater(() -> applyAddressLabelSkinToLegend(pie));
    }

    protected void refreshPieTooltips(PieChart pie) {
        final double totalSum = getPieTotal(pie);
        pie.getData().stream().filter(data -> data.getNode() != null).forEach(data -> Tooltip.install(data.getNode(), new Tooltip(getPieTooltipText(data, totalSum))));
    }

    private double getPieTotal(PieChart pie) {
        return pie.getData().stream().map(PieChart.Data::getPieValue).mapToDouble(Double::doubleValue).sum();
    }

    private String getPieTooltipText(PieChart.Data data, double totalSum) {
        UnitFormat format = Config.get().getUnitFormat() == null ? UnitFormat.DOT : Config.get().getUnitFormat();
        double percent = 100.0 * (data.getPieValue() / totalSum);
        String satsValue = format.formatSatsValue((long)data.getPieValue()) + " " + com.sparrowwallet.drongo.BitcoinUnit.SATOSHIS.getLabel();
        String btcValue = format.formatBtcValue((long)data.getPieValue()) + " " + com.sparrowwallet.drongo.BitcoinUnit.BTC.getLabel();
        return data.getName() + "\n" + (Config.get().getBitcoinUnit() == BitcoinUnit.BTC ? btcValue : satsValue) + " (" + format.formatDecimalValue(percent, 1) + "%)";
    }

    private void applyAddressLabelSkinToLegend(PieChart pie) {
        pie.lookupAll(".chart-legend-item").forEach(node -> {
            if(node instanceof Label label) {
                String text = label.getText();
                label.setSkin(new AddressLabelSkin(label));
                label.setText("");
                label.setText(text);
            }
        });
    }

    public void close() {
        EventManager.get().unregister(this);
    }

    @Subscribe
    public void transactionTabsClosed(TransactionTabsClosedEvent event) {
        for(TransactionTabData tabData : event.getClosedTransactionTabData()) {
            if(tabData.getTransactionData() == getTransactionForm().getTransactionData()) {
                close();
            }
        }
    }

    public static class TransactionReferenceContextMenu extends ContextMenu {
        public TransactionReferenceContextMenu(String reference) {
            MenuItem referenceItem = new MenuItem("Copy Reference");
            referenceItem.setOnAction(AE -> {
                hide();
                ClipboardContent content = new ClipboardContent();
                content.putString(reference);
                Clipboard.getSystemClipboard().setContent(content);
            });
            getItems().add(referenceItem);
        }
    }
}
