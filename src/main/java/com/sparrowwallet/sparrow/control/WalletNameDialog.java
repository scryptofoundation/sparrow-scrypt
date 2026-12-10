package com.sparrowwallet.sparrow.control;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.sparrow.AppServices;
import com.sparrowwallet.sparrow.glyphfont.FontAwesome5;
import com.sparrowwallet.sparrow.io.Config;
import com.sparrowwallet.sparrow.io.Storage;
import com.sparrowwallet.sparrow.net.ServerType;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;
import org.controlsfx.control.textfield.CustomTextField;
import org.controlsfx.control.textfield.TextFields;
import org.controlsfx.glyphfont.Glyph;
import org.controlsfx.validation.ValidationResult;
import org.controlsfx.validation.ValidationSupport;
import org.controlsfx.validation.Validator;
import org.controlsfx.validation.decoration.StyleClassValidationDecoration;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;

public class WalletNameDialog extends Dialog<WalletNameDialog.NameAndBirthDate> {
    private final CustomTextField name;
    private final ComboBox<Coin> coinCombo;
    private final CheckBox existingCheck;
    private final DatePicker existingPicker;

    public WalletNameDialog() {
        this("");
    }

    public WalletNameDialog(String initialName) {
        this(initialName, false);
    }

    public WalletNameDialog(String initialName, boolean hasExistingTransactions) {
        this(initialName, hasExistingTransactions, null);
    }

    public WalletNameDialog(String initialName, boolean hasExistingTransactions, Date startDate) {
        this(initialName, hasExistingTransactions, startDate, false);
    }

    public WalletNameDialog(String initialName, boolean hasExistingTransactions, Date startDate, boolean rename) {
        this(initialName, hasExistingTransactions, null, startDate, rename);
    }

    public WalletNameDialog(String initialName, boolean hasExistingTransactions, PolicyType walletPolicyType, Date startDate, boolean rename) {
        final DialogPane dialogPane = getDialogPane();
        AppServices.setStageIcon(dialogPane.getScene().getWindow());
        boolean requestBirthDate = !rename && (walletPolicyType == PolicyType.SINGLE_SP || Config.get().getServerType() == null || Config.get().getServerType() == ServerType.BITCOIN_CORE);

        setTitle("Wallet Name");
        dialogPane.setHeaderText("Enter a name for this wallet:");
        dialogPane.getStylesheets().add(AppServices.class.getResource("general.css").toExternalForm());
        dialogPane.getButtonTypes().addAll(ButtonType.CANCEL);
        dialogPane.setPrefWidth(460);
        dialogPane.setPrefHeight((requestBirthDate ? 250 : 200) + (rename ? 0 : 50));
        dialogPane.getScene().addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                WalletNameDialog.this.close();
            }
        });
        AppServices.moveToActiveWindowScreen(this);

        Glyph wallet = new Glyph(FontAwesome5.FONT_NAME, FontAwesome5.Glyph.WALLET);
        wallet.setFontSize(50);
        dialogPane.setGraphic(new DecorativePane(wallet));

        final VBox content = new VBox(20);
        name = (CustomTextField)TextFields.createClearableTextField();
        name.setTextFormatter(new TextFormatter<>((change) -> {
            change.setText(change.getText().replaceAll("[\\\\/:*?\"<>|;`]", "_"));
            return change;
        }));
        name.setText(initialName);
        //The dialog header is the field's only label, so a hidden label names it for screen readers with no visible change
        Label nameLabel = new Label("Wallet name");
        nameLabel.setLabelFor(name);
        nameLabel.setVisible(false);
        nameLabel.setManaged(false);
        content.getChildren().addAll(name, nameLabel);

        HBox coinBox = new HBox(10);
        Label coinLabel = new Label("Coin:");
        coinLabel.setTranslateY(4);
        coinCombo = new ComboBox<>();
        //Only coins that run on this network: test mode switches every coin at once
        coinCombo.getItems().addAll(Coin.availableOn(com.sparrowwallet.drongo.Network.get()));
        coinCombo.setValue(coinCombo.getItems().contains(Coin.get()) ? Coin.get() : Coin.LITECOIN);
        coinCombo.setConverter(new StringConverter<>() {
            @Override
            public String toString(Coin coin) {
                return coin == null ? "" : coin.toDisplayString() + " (" + coin.getTicker() + ")";
            }

            @Override
            public Coin fromString(String string) {
                throw new UnsupportedOperationException();
            }
        });
        coinBox.getChildren().addAll(coinLabel, coinCombo);
        if(!rename) {
            content.getChildren().add(coinBox);
        }

        HBox existingBox = new HBox(10);
        existingCheck = new CheckBox("Has existing transactions");
        existingCheck.setPadding(new Insets(5, 0, 0, 0));
        existingBox.getChildren().add(existingCheck);

        existingPicker = new DatePicker();
        existingPicker.setConverter(new DateStringConverter());
        existingPicker.setEditable(false);
        existingPicker.setPrefWidth(130);
        existingPicker.managedProperty().bind(existingPicker.visibleProperty());
        existingPicker.setVisible(false);
        existingBox.getChildren().add(existingPicker);

        HelpLabel helpLabel = new HelpLabel();
        helpLabel.setHelpText("Select an approximate date earlier than the first wallet transaction.");
        helpLabel.setTranslateY(5);
        helpLabel.managedProperty().bind(helpLabel.visibleProperty());
        helpLabel.visibleProperty().bind(existingPicker.visibleProperty());
        existingBox.getChildren().add(helpLabel);

        existingCheck.selectedProperty().addListener((observable, oldValue, newValue) -> {
            if(newValue) {
                existingCheck.setText("Has existing transactions starting from");
                existingPicker.setVisible(true);
            } else {
                existingCheck.setText("Has existing transactions");
                existingPicker.setVisible(false);
            }
        });

        if(requestBirthDate) {
            content.getChildren().add(existingBox);
            if(hasExistingTransactions) {
                existingCheck.setSelected(true);
            }
            if(startDate != null) {
                existingPicker.setValue(startDate.toInstant().atZone(ZoneId.systemDefault()).toLocalDate());
            }
        }

        dialogPane.setContent(content);

        ValidationSupport validationSupport = new ValidationSupport();
        Platform.runLater( () -> {
            validationSupport.setValidationDecorator(new StyleClassValidationDecoration());
            validationSupport.registerValidator(name, Validator.combine(
                    Validator.createEmptyValidator("Wallet name is required"),
                    (Control c, String newValue) -> ValidationResult.fromErrorIf( c, "Wallet name is not unique", Storage.walletExists(newValue))
            ));
            validationSupport.registerValidator(existingPicker, Validator.combine(
                    (Control c, LocalDate newValue) -> ValidationResult.fromErrorIf( c, "Birth date not specified", existingCheck.isSelected() && newValue == null)
            ));
        });

        final ButtonType okButtonType = new javafx.scene.control.ButtonType((rename ? "Rename" : "Create") + " Wallet", ButtonBar.ButtonData.OK_DONE);
        dialogPane.getButtonTypes().addAll(okButtonType);
        Button okButton = (Button) dialogPane.lookupButton(okButtonType);
        BooleanBinding isInvalid = Bindings.createBooleanBinding(() ->
                name.getText().trim().length() == 0 || Storage.walletExists(name.getText()) || (existingCheck.isSelected() && existingPicker.getValue() == null), name.textProperty(), existingCheck.selectedProperty(), existingPicker.valueProperty());
        okButton.disableProperty().bind(isInvalid);

        name.setPromptText("Wallet Name");
        Platform.runLater(name::requestFocus);
        setResultConverter(dialogButton -> dialogButton == okButtonType ? new NameAndBirthDate(name.getText().trim(), existingPicker.getValue(), coinCombo.getValue()) : null);
    }

    /**
     * Shows the coin but does not let it change - for a wallet whose keys were already derived under that coin
     * (imports), where picking another coin would only relabel keys from the wrong chain.
     */
    public void setFixedCoin(Coin coin) {
        coinCombo.setValue(coin);
        coinCombo.setDisable(true);
    }

    /** Offers only these coins and selects the first: for a wallet made from another wallet's seed, which is not offered its own coin. */
    public void setCoinChoices(java.util.List<Coin> coins) {
        coinCombo.getItems().setAll(coins);
        coinCombo.setValue(coins.getFirst());
    }

    public static class NameAndBirthDate {
        private final String name;
        private final Date birthDate;
        private final Coin coin;

        public NameAndBirthDate(String name, LocalDate birthLocalDate) {
            this(name, birthLocalDate, Coin.get());
        }

        public NameAndBirthDate(String name, LocalDate birthLocalDate, Coin coin) {
            this.name = name;
            this.birthDate = (birthLocalDate == null ? null : Date.from(birthLocalDate.atStartOfDay().atZone(ZoneId.systemDefault()).toInstant()));
            this.coin = coin;
        }

        public String getName() {
            return name;
        }

        public Date getBirthDate() {
            return birthDate;
        }

        public Coin getCoin() {
            return coin;
        }
    }
}
