package com.sparrowwallet.sparrow;

import com.beust.jcommander.JCommander;
import com.google.common.eventbus.Subscribe;
import com.sparrowwallet.drongo.*;
import com.sparrowwallet.drongo.address.Address;
import com.sparrowwallet.drongo.crypto.*;
import com.sparrowwallet.drongo.dns.DnsPayment;
import com.sparrowwallet.drongo.dns.DnsPaymentCache;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.*;
import com.sparrowwallet.drongo.psbt.*;
import com.sparrowwallet.drongo.silentpayments.InvalidSilentPaymentException;
import com.sparrowwallet.drongo.silentpayments.SilentPaymentAddress;
import com.sparrowwallet.drongo.wallet.*;
import com.sparrowwallet.hummingbird.UR;
import com.sparrowwallet.hummingbird.registry.CryptoPSBT;
import com.sparrowwallet.sparrow.control.*;
import com.sparrowwallet.sparrow.event.*;
import com.sparrowwallet.sparrow.glyphfont.FontAwesome5;
import com.sparrowwallet.sparrow.io.*;
import com.sparrowwallet.sparrow.io.bbqr.BBQR;
import com.sparrowwallet.sparrow.io.bbqr.BBQRType;
import com.sparrowwallet.sparrow.net.ElectrumServer;
import com.sparrowwallet.sparrow.net.Protocol;
import com.sparrowwallet.sparrow.net.ServerType;
import com.sparrowwallet.sparrow.settings.SettingsGroup;
import com.sparrowwallet.sparrow.settings.SettingsDialog;
import com.sparrowwallet.sparrow.paynym.PayNymDialog;
import com.sparrowwallet.sparrow.transaction.TransactionCoin;
import com.sparrowwallet.sparrow.transaction.TransactionController;
import com.sparrowwallet.sparrow.transaction.TransactionData;
import com.sparrowwallet.sparrow.transaction.TransactionView;
import com.sparrowwallet.sparrow.wallet.Entry;
import com.sparrowwallet.sparrow.wallet.Function;
import com.sparrowwallet.sparrow.wallet.SameSeedCoinWallets;
import com.sparrowwallet.sparrow.wallet.WalletController;
import com.sparrowwallet.sparrow.wallet.WalletForm;
import com.sparrowwallet.sparrow.wallet.WalletLink;
import de.jangassen.MenuToolkit;
import javafx.animation.*;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.WeakChangeListener;
import javafx.collections.ListChangeListener;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.fxml.Initializable;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.stage.*;
import javafx.stage.Window;
import javafx.util.Duration;
import org.controlsfx.control.Notifications;
import org.controlsfx.control.StatusBar;
import org.controlsfx.glyphfont.FontAwesome;
import org.controlsfx.glyphfont.Glyph;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.ParseException;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;

import static com.sparrowwallet.sparrow.AppServices.*;
import static com.sparrowwallet.sparrow.control.DownloadVerifierDialog.*;

public class AppController implements Initializable {
    private static final Logger log = LoggerFactory.getLogger(AppController.class);
    private static final double NARROW_WINDOW_WIDTH = 900;

    public static final String DRAG_OVER_CLASS = "drag-over";
    public static final String LONG_TRANSACTION_TAB_CLASS = "long-transaction-tab";
    public static final int TAB_LABEL_MAX_WIDTH = 300;
    public static final double TAB_LABEL_GRAPHIC_OPACITY_INACTIVE = 0.8;
    public static final double TAB_LABEL_GRAPHIC_OPACITY_ACTIVE = 0.95;
    public static final String LOADING_TRANSACTIONS_MESSAGE = "Loading wallet, select Transactions tab to view...";
    public static final String CONNECTION_FAILED_PREFIX = "Connection failed: ";
    public static final String TRYING_ANOTHER_SERVER_MESSAGE = "trying another server...";

    @FXML
    private VBox rootBox;

    @FXML
    private MenuItem saveTransaction;

    @FXML
    private MenuItem showTransaction;

    @FXML
    private Menu savePSBT;

    @FXML
    private MenuItem savePSBTBinary;

    @FXML
    private MenuItem showPSBT;

    @FXML
    private MenuItem exportWallet;

    @FXML
    private MenuItem renameWallet;

    @FXML
    private MenuItem deleteWallet;

    @FXML
    private MenuItem closeTab;

    @FXML
    private Menu fileMenu;

    @FXML
    private Menu viewMenu;

    @FXML
    private Menu toolsMenu;

    @FXML
    private Menu helpMenu;

    @FXML
    private MenuItem openTransactionIdItem;

    @FXML
    private ToggleGroup bitcoinUnit;

    @FXML
    private ToggleGroup unitFormat;

    @FXML
    private CheckMenuItem chunkAddresses;

    @FXML
    private CheckMenuItem hideEmptyUsedAddresses;
    private static final BooleanProperty hideEmptyUsedAddressesProperty = new SimpleBooleanProperty();

    @FXML
    private ToggleGroup theme;

    @FXML
    private CheckMenuItem openWalletsInNewWindows;
    private static final BooleanProperty openWalletsInNewWindowsProperty = new SimpleBooleanProperty();

    @FXML
    private CheckMenuItem hideAmounts;

    @FXML
    private CheckMenuItem useHdCameraResolution;
    private static final BooleanProperty useHdCameraResolutionProperty = new SimpleBooleanProperty();

    @FXML
    private CheckMenuItem mirrorCameraImage;
    private static final BooleanProperty mirrorCameraImageProperty = new SimpleBooleanProperty();

    @FXML
    private CheckMenuItem showLoadingLog;
    private static final BooleanProperty showLoadingLogProperty = new SimpleBooleanProperty();

    @FXML
    private CheckMenuItem showTxHex;
    private static final BooleanProperty showTxHexProperty = new SimpleBooleanProperty();

    @FXML
    private MenuItem minimizeToTray;

    @FXML
    private MenuItem lockWallet;

    @FXML
    private MenuItem lockAllWallets;

    @FXML
    private MenuItem showWalletSummary;

    @FXML
    private MenuItem searchWallet;

    @FXML
    private MenuItem refreshWallet;

    @FXML
    private Menu goToMenu;

    @FXML
    private MenuItem sendToMany;

    @FXML
    private MenuItem sweepPrivateKey;

    @FXML
    private MenuItem showPayNym;

    @FXML
    private Menu switchServer;

    @FXML
    private CheckMenuItem preventSleep;
    private static final BooleanProperty preventSleepProperty = new SimpleBooleanProperty();

    @FXML
    private Menu restart;

    @FXML
    private MenuItem aboutMenuItem;

    @FXML
    private StackPane rootStack;

    @FXML
    private StackPane noTabsPane;

    @FXML
    private TabPane tabs;

    @FXML
    private StatusBar statusBar;

    @FXML
    private UnlabeledToggleSwitch serverToggle;

    private final Label connectionLabel = new Label();
    private Integer connectionLabelHeight;
    private final Map<String, String> resolvedNodeIps = new java.util.concurrent.ConcurrentHashMap<>();

    private Storage.KeyDerivationService keyDerivationService;
    //Held here while it runs: a task reaches its service only through weak listeners
    private Storage.DecryptWalletService coinWalletDecryptService;

    private PauseTransition wait;

    private Timeline statusTimeline;

    private SearchWalletDialog searchWalletDialog;

    private SendToManyDialog sendToManyDialog;

    private DownloadVerifierDialog downloadVerifierDialog;

    private Tab previouslySelectedTab;

    private boolean subTabsVisible;

    private final Set<Wallet> loadingWallets = new LinkedHashSet<>();

    private final Set<Wallet> emptyLoadingWallets = new LinkedHashSet<>();

    private final Map<File, File> renamedWallets = new HashMap<>();

    private final ChangeListener<Boolean> serverToggleOnlineListener = (observable, oldValue, newValue) -> {
        Platform.runLater(() -> {
            setServerToggleTooltip(getCurrentBlockHeight());
            setTorIcon();
        });
    };

    private final ListChangeListener<Tab> tabsChangeListener = (c) -> {
        if(c.next() && (c.wasAdded() || c.wasRemoved())) {
            if(c.wasRemoved() && previouslySelectedTab != null) {
                tabs.getSelectionModel().select(previouslySelectedTab);
            }

            boolean walletAdded = c.getAddedSubList().stream().anyMatch(tab -> ((TabData) tab.getUserData()).getType() == TabData.TabType.WALLET);
            boolean walletRemoved = c.getRemoved().stream().anyMatch(tab -> ((TabData) tab.getUserData()).getType() == TabData.TabType.WALLET);
            if(walletAdded || walletRemoved) {
                EventManager.get().post(new OpenWalletsEvent(tabs.getScene().getWindow(), getOpenWalletTabData()));
            }

            List<WalletTabData> closedWalletTabs = c.getRemoved().stream().filter(tab -> tab.getUserData() instanceof WalletTabData)
                    .flatMap(tab -> ((TabPane) tab.getContent()).getTabs().stream().filter(AppController::isWalletSubTab).map(subTab -> (WalletTabData) subTab.getUserData())).collect(Collectors.toList());
            if(!closedWalletTabs.isEmpty()) {
                EventManager.get().post(new WalletTabsClosedEvent(closedWalletTabs));
            }

            List<TransactionTabData> closedTransactionTabs = c.getRemoved().stream().map(tab -> (TabData) tab.getUserData())
                    .filter(tabData -> tabData.getType() == TabData.TabType.TRANSACTION).map(tabData -> (TransactionTabData) tabData).collect(Collectors.toList());
            if(!closedTransactionTabs.isEmpty()) {
                EventManager.get().post(new TransactionTabsClosedEvent(closedTransactionTabs));
            }

            closeTab.setDisable(tabs.getTabs().isEmpty());
            if(tabs.getTabs().isEmpty()) {
                Stage tabStage = (Stage) tabs.getScene().getWindow();
                tabStage.setTitle(SparrowWallet.APP_NAME);
                saveTransaction.setVisible(true);
                saveTransaction.setDisable(true);
                exportWallet.setDisable(true);
            }
        }
    };

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        EventManager.get().register(this);
    }

    void initializeView() {
        Platform.runLater(this::setPlatformApplicationMenu);

        rootStack.getScene().getWindow().setOnHiding(windowEvent -> {
            if(searchWalletDialog != null && searchWalletDialog.isShowing()) {
                searchWalletDialog.close();
            }
            if(sendToManyDialog != null && sendToManyDialog.isShowing()) {
                sendToManyDialog.close();
            }
        });

        rootStack.setOnDragOver(event -> {
            if(event.getGestureSource() != rootStack && event.getDragboard().hasFiles()) {
                event.acceptTransferModes(TransferMode.LINK);
            }
            event.consume();
        });

        rootStack.setOnDragDropped(event -> {
            Dragboard db = event.getDragboard();
            boolean success = false;
            if(db.hasFiles()) {
                openFiles(db.getFiles());
                success = true;
            }
            event.setDropCompleted(success);
            event.consume();
        });

        rootStack.setOnDragEntered(event -> {
            rootStack.getStyleClass().add(DRAG_OVER_CLASS);
        });

        rootStack.setOnDragExited(event -> {
            rootStack.getStyleClass().removeAll(DRAG_OVER_CLASS);
        });

        tabs.getSelectionModel().selectedItemProperty().addListener((observable, previouslySelectedTab, selectedTab) -> {
            if(tabs.getTabs().contains(previouslySelectedTab)) {
                this.previouslySelectedTab = previouslySelectedTab;
            }
            tabs.getTabs().forEach(tab -> tab.getGraphic().setOpacity(TAB_LABEL_GRAPHIC_OPACITY_INACTIVE));
            if(selectedTab != null) {
                selectedTab.getGraphic().setOpacity(TAB_LABEL_GRAPHIC_OPACITY_ACTIVE);

                TabData tabData = (TabData)selectedTab.getUserData();
                if(tabData.getType() == TabData.TabType.TRANSACTION) {
                    EventManager.get().post(new TransactionTabSelectedEvent(selectedTab));
                } else if(tabData.getType() == TabData.TabType.WALLET) {
                    EventManager.get().post(new WalletTabSelectedEvent(selectedTab));
                }
            }
        });

        //Draggle tabs introduce unwanted movement when selecting between them
        //tabs.setTabDragPolicy(TabPane.TabDragPolicy.REORDER);
        tabs.getTabs().addListener(tabsChangeListener);
        noTabsPane.visibleProperty().bind(Bindings.isEmpty(tabs.getTabs()));

        tabs.getScene().getWindow().setOnCloseRequest(event -> {
            EventManager.get().unregister(this);
            EventManager.get().post(new OpenWalletsEvent(tabs.getScene().getWindow(), Collections.emptyList()));
        });

        tabs.setPickOnBounds(false);

        registerShortcuts();

        BitcoinUnit unit = Config.get().getBitcoinUnit();
        if(unit == null) {
            unit = BitcoinUnit.AUTO;
            Config.get().setBitcoinUnit(unit);
        }
        final BitcoinUnit selectedUnit = unit;
        Optional<Toggle> selectedUnitToggle = bitcoinUnit.getToggles().stream().filter(toggle -> selectedUnit.equals(toggle.getUserData())).findFirst();
        selectedUnitToggle.ifPresent(toggle -> bitcoinUnit.selectToggle(toggle));
        Optional<Toggle> otherUnitToggle = bitcoinUnit.getToggles().stream().filter(toggle ->
                (List.of(BitcoinUnit.AUTO, BitcoinUnit.SATOSHIS).contains(selectedUnit) && BitcoinUnit.BTC.equals(toggle.getUserData()) || (selectedUnit == BitcoinUnit.BTC && BitcoinUnit.SATOSHIS.equals(toggle.getUserData())))).findFirst();
        otherUnitToggle.ifPresent(toggle -> ((RadioMenuItem)toggle).setAccelerator(new KeyCodeCombination(KeyCode.B, KeyCombination.SHORTCUT_DOWN)));

        UnitFormat format = Config.get().getUnitFormat();
        if(format == null) {
            format = UnitFormat.DOT;
            Config.get().setUnitFormat(format);
        }
        final UnitFormat selectedFormat = format;
        Optional<Toggle> selectedFormatToggle = unitFormat.getToggles().stream().filter(toggle -> selectedFormat.equals(toggle.getUserData())).findFirst();
        selectedFormatToggle.ifPresent(toggle -> unitFormat.selectToggle(toggle));

        chunkAddresses.setSelected(Config.get().isChunkAddresses());
        if(Config.get().isChunkAddresses()) {
            rootBox.getStyleClass().add("chunk-addresses");
        }
        if(Network.get() != Network.MAINNET) {
            rootBox.getStyleClass().add("network-" + Network.get().getName());
        }
        rootBox.widthProperty().addListener((_, _, width) -> {
            boolean narrow = width.doubleValue() < NARROW_WINDOW_WIDTH;
            if(narrow && !rootBox.getStyleClass().contains("narrow-window")) {
                rootBox.getStyleClass().add("narrow-window");
            } else if(!narrow) {
                rootBox.getStyleClass().remove("narrow-window");
            }
        });
        hideEmptyUsedAddressesProperty.set(Config.get().isHideEmptyUsedAddresses());
        hideEmptyUsedAddresses.selectedProperty().bindBidirectional(hideEmptyUsedAddressesProperty);

        Theme configTheme = Config.get().getTheme();
        if(configTheme == null) {
            configTheme = Theme.SYSTEM;
            Config.get().setTheme(Theme.SYSTEM);
        }
        final Theme selectedTheme = configTheme;
        Optional<Toggle> selectedThemeToggle = theme.getToggles().stream().filter(toggle -> selectedTheme.equals(toggle.getUserData())).findFirst();
        selectedThemeToggle.ifPresent(toggle -> theme.selectToggle(toggle));
        setTheme(null);

        openWalletsInNewWindowsProperty.set(Config.get().isOpenWalletsInNewWindows());
        openWalletsInNewWindows.selectedProperty().bindBidirectional(openWalletsInNewWindowsProperty);
        hideAmounts.setSelected(Config.get().isHideAmounts());
        useHdCameraResolutionProperty.set(Config.get().getWebcamResolution() == null || Config.get().getWebcamResolution().isWidescreenAspect());
        useHdCameraResolution.selectedProperty().bindBidirectional(useHdCameraResolutionProperty);
        mirrorCameraImageProperty.set(Config.get().isMirrorCapture());
        mirrorCameraImage.selectedProperty().bindBidirectional(mirrorCameraImageProperty);
        showTxHexProperty.set(Config.get().isShowTransactionHex());
        showTxHex.selectedProperty().bindBidirectional(showTxHexProperty);
        showLoadingLogProperty.set(Config.get().isShowLoadingLog());
        showLoadingLog.selectedProperty().bindBidirectional(showLoadingLogProperty);
        preventSleepProperty.set(Config.get().isPreventSleep());
        preventSleep.selectedProperty().bindBidirectional(preventSleepProperty);

        MenuItem homeItem = new MenuItem("Home Folder...");
        homeItem.setOnAction(this::restartInHome);
        restart.getItems().add(homeItem);
        List<Network> networks = new ArrayList<>(List.of(Network.MAINNET, Network.TESTNET, Network.TESTNET4, Network.SIGNET));
        networks.remove(Network.get());
        for(Network network : networks) {
            MenuItem networkItem = new MenuItem(network.toDisplayString());
            networkItem.setOnAction(event -> restart(event, network));
            restart.getItems().add(networkItem);
        }
        restart.setVisible(System.getProperty(SparrowWallet.JPACKAGE_APP_PATH) != null);
        aboutMenuItem.setText("About " + SparrowWallet.APP_NAME);

        saveTransaction.setDisable(true);
        showTransaction.visibleProperty().bind(Bindings.and(saveTransaction.visibleProperty(), saveTransaction.disableProperty().not()));
        showTransaction.disableProperty().bind(saveTransaction.disableProperty());
        savePSBT.visibleProperty().bind(saveTransaction.visibleProperty().not());
        savePSBTBinary.disableProperty().bind(saveTransaction.visibleProperty());
        showPSBT.visibleProperty().bind(saveTransaction.visibleProperty().not());
        exportWallet.setDisable(true);
        renameWallet.disableProperty().bind(exportWallet.disableProperty());
        deleteWallet.disableProperty().bind(exportWallet.disableProperty());
        closeTab.setDisable(true);
        lockWallet.setDisable(true);
        showWalletSummary.disableProperty().bind(exportWallet.disableProperty());
        searchWallet.disableProperty().bind(exportWallet.disableProperty());
        refreshWallet.disableProperty().bind(Bindings.or(exportWallet.disableProperty(), Bindings.or(serverToggle.disableProperty(), AppServices.onlineProperty().not())));
        sendToMany.disableProperty().bind(exportWallet.disableProperty());
        goToMenu.getItems().forEach(item -> item.disableProperty().bind(exportWallet.disableProperty()));
        sweepPrivateKey.disableProperty().bind(Bindings.or(serverToggle.disableProperty(), AppServices.onlineProperty().not()));
        showPayNym.setDisable(true);

        configureSwitchServer();
        setServerType(Config.get().getServerType());
        serverToggle.setSelected(isConnected());
        serverToggle.setDisable(!Config.get().hasServer());
        onlineProperty().bindBidirectional(serverToggle.selectedProperty());
        onlineProperty().addListener(new WeakChangeListener<>(serverToggleOnlineListener));
        //Always-visible network + server, left of the toggle (the status text itself is transient)
        connectionLabel.setPadding(new Insets(0, 10, 0, 0));
        statusBar.getRightItems().addFirst(connectionLabel);
        updateConnectionLabel(null);
        serverToggle.addEventHandler(MouseEvent.MOUSE_CLICKED, event -> {
            Config.get().setMode(serverToggle.isSelected() ? Mode.ONLINE : Mode.OFFLINE);
        });

        openTransactionIdItem.disableProperty().bind(onlineProperty().not());
        setNetworkLabel();
    }

    private void registerShortcuts() {
        OsType osType = OsType.getCurrent();
        if(osType == OsType.MACOS) {
            tabs.getScene().addEventFilter(KeyEvent.KEY_PRESSED, event -> {
                if(event.isShortcutDown() && event.isAltDown() && (event.getCode() == KeyCode.LEFT || event.getCode() == KeyCode.RIGHT)) {
                    int currentIndex = tabs.getSelectionModel().getSelectedIndex();
                    if(event.getCode() == KeyCode.LEFT && currentIndex > 0) {
                        tabs.getSelectionModel().select(currentIndex - 1);
                    } else if(event.getCode() == KeyCode.RIGHT && currentIndex < tabs.getTabs().size() - 1) {
                        tabs.getSelectionModel().select(currentIndex + 1);
                    }
                }
            });
        }
    }

    private void setPlatformApplicationMenu() {
        OsType osType = OsType.getCurrent();
        if(osType == OsType.MACOS && Interface.get() == Interface.DESKTOP) {
            MenuToolkit tk = MenuToolkit.toolkit();
            MenuItem settings = new MenuItem("Settings...");
            settings.setOnAction(this::openSettings);
            settings.setAccelerator(new KeyCodeCombination(KeyCode.COMMA, KeyCombination.META_DOWN));
            Menu defaultApplicationMenu = new Menu("Apple", null, tk.createAboutMenuItem(SparrowWallet.APP_NAME, getAboutStage()), new SeparatorMenuItem(),
                    settings, new SeparatorMenuItem(),
                    tk.createHideMenuItem(SparrowWallet.APP_NAME), tk.createHideOthersMenuItem(), tk.createUnhideAllMenuItem(), new SeparatorMenuItem(),
                    tk.createQuitMenuItem(SparrowWallet.APP_NAME));
            tk.setApplicationMenu(defaultApplicationMenu);

            fileMenu.getItems().removeIf(item -> item.getStyleClass().contains("osxHide"));
            toolsMenu.getItems().removeIf(item -> item.getStyleClass().contains("osxHide"));
            helpMenu.getItems().removeIf(item -> item.getStyleClass().contains("osxHide"));
        } else if(osType == OsType.WINDOWS) {
            toolsMenu.getItems().removeIf(item -> item.getStyleClass().contains("windowsHide"));
        }

        if(osType == OsType.UNIX || !TrayManager.isSupported()) {
            viewMenu.getItems().remove(minimizeToTray);
        }
    }

    private void setNetworkLabel() {
        if(Network.get() != Network.MAINNET) {
            Platform.runLater(() -> {
                StackPane tabBackground = (StackPane)tabs.lookup(".tab-header-background");
                if(tabBackground != null) {
                    HBox hBox = new HBox();
                    Label label = new Label(Network.get().toDisplayString());
                    label.setPadding(new Insets(0, 10, 0, 0));
                    hBox.getChildren().add(label);
                    hBox.setAlignment(Pos.CENTER_RIGHT);
                    tabBackground.getChildren().add(hBox);
                }
            });
        }
    }

    public void showIntroduction(ActionEvent event) {
        WelcomeDialog welcomeDialog = new WelcomeDialog();
        welcomeDialog.initOwner(rootStack.getScene().getWindow());
        Optional<Mode> optionalMode = welcomeDialog.showAndWait();
        if(optionalMode.isPresent() && optionalMode.get().equals(Mode.ONLINE)) {
            openSettings(SettingsGroup.SERVER);
        }
    }

    //Help goes to this fork's own repository, not Sparrow Wallet's: its users report coin-specific problems upstream cannot fix
    private static final String PROJECT_URL = "https://github.com/scryptofoundation/sparrow-scrypt";

    public void showDocumentation(ActionEvent event) {
        AppServices.get().getApplication().getHostServices().showDocument(PROJECT_URL + "/wiki");
    }

    public void showLogFile(ActionEvent event) throws IOException {
        File logFile = new File(Storage.getStateHome(), "sparrow.log");
        if(logFile.exists()) {
            AppServices.get().getApplication().getHostServices().showDocument(logFile.toPath().toUri().toString());
        } else {
            AppServices.showErrorDialog("Log file unavailable", "Cannot find log file at " + logFile.getCanonicalPath());
        }
    }

    public void openSupport(ActionEvent event) {
        AppServices.get().getApplication().getHostServices().showDocument(PROJECT_URL + "/issues");
    }

    public void submitBugReport(ActionEvent event) {
        ButtonType supportType = new ButtonType("Get Support", ButtonBar.ButtonData.LEFT);
        ButtonType bugType = new ButtonType("Submit Bug Report", ButtonBar.ButtonData.YES);
        Optional<ButtonType> optResponse = showWarningDialog("Submit Bug Report", "Please note that this facility is for bug reports and feature requests only. There is a community of " + SparrowWallet.APP_NAME + " users who can assist with support requests.", supportType, bugType);

        if(optResponse.isPresent()) {
            if(optResponse.get() == bugType) {
                AppServices.get().getApplication().getHostServices().showDocument(PROJECT_URL + "/issues/new/choose");
            } else {
                openSupport(event);
            }
        }
    }

    public void showAbout(ActionEvent event) {
        Stage aboutStage = getAboutStage();
        aboutStage.show();
    }

    private Stage getAboutStage() {
        try {
            FXMLLoader loader = new FXMLLoader(AppController.class.getResource("about.fxml"));
            StackPane root = loader.load();
            AboutController controller = loader.getController();
            com.sparrowwallet.sparrow.control.BrandingHelper.apply(root);

            if(OsType.getCurrent() == OsType.WINDOWS) {
                root.setBorder(new Border(new BorderStroke(Color.DARKGRAY, BorderStrokeStyle.SOLID, CornerRadii.EMPTY, BorderWidths.DEFAULT)));
            }

            Stage stage = new Stage(StageStyle.UNDECORATED);
            stage.setTitle("About " + SparrowWallet.APP_NAME);
            stage.initOwner(tabs.getScene().getWindow());
            stage.initModality(Modality.WINDOW_MODAL);
            stage.setResizable(false);
            Scene scene = new Scene(root);
            AppServices.onEscapePressed(scene, stage::close);
            stage.setScene(scene);
            controller.setStage(stage);
            controller.initializeView();
            setStageIcon(stage);
            stage.setOnShowing(event -> {
                //The macOS application menu reuses a single About stage, so the theme may have changed since it was created
                controller.refreshTheme();
                AppServices.moveToActiveWindowScreen(stage, 600, 460);
            });

            return stage;
        } catch(IOException e) {
            log.error("Error loading about stage", e);
        }

        return null;
    }

    public void installUdevRules(ActionEvent event) {
        String commands = """
                sudo install -m 644 /opt/sparrowwallet/lib/runtime/conf/udev/*.rules /etc/udev/rules.d
                sudo udevadm control --reload
                sudo udevadm trigger
                sudo groupadd -f -r plugdev
                sudo usermod -aG plugdev `whoami`
                """;
        String home = System.getProperty(SparrowWallet.JPACKAGE_APP_PATH);
        //The app path is the launcher, <install dir>/bin/<launcher>; each flavor installs to its own folder under /opt
        if(home != null && home.contains("/bin/")) {
            home = home.substring(0, home.lastIndexOf("/bin/") + 1);
            commands = commands.replace("/opt/sparrowwallet/", home);
        }

        TextAreaDialog dialog = new TextAreaDialog(commands, false);
        dialog.initOwner(rootStack.getScene().getWindow());
        dialog.setTitle("Install udev Rules");
        dialog.getDialogPane().setHeaderText("""
                Installing udev rules ensures devices can connect over USB.
                These commands require root privileges.
                Open a shell and enter the following.
                """);
        dialog.showAndWait();
    }

    public void openTransactionFromFile(ActionEvent event) {
        openTransactionFromFile(event, null);
    }

    private void openTransactionFromFile(ActionEvent event, PSBT contextPsbt) {
        Stage window = new Stage();

        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Open Transaction");
        fileChooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("All Files", OsType.getCurrent().equals(OsType.UNIX) ? "*" : "*.*"),
                new FileChooser.ExtensionFilter("PSBT", "*.psbt"),
                new FileChooser.ExtensionFilter("TXN", "*.txn")
        );

        AppServices.moveToActiveWindowScreen(window, 800, 450);
        List<File> files = fileChooser.showOpenMultipleDialog(window);
        if(files != null) {
            for(File file : files) {
                openTransactionFile(file, contextPsbt);
            }
        }
    }

    private void openTransactionFile(File file, PSBT contextPsbt) {
        if(contextPsbt == null) {
            for(Tab tab : tabs.getTabs()) {
                TabData tabData = (TabData)tab.getUserData();
                if(tabData instanceof TransactionTabData) {
                    TransactionTabData transactionTabData = (TransactionTabData)tabData;
                    if(file.equals(transactionTabData.getFile())) {
                        tabs.getSelectionModel().select(tab);
                        return;
                    }
                }
            }
        }

        if(file.exists()) {
            try {
                byte[] bytes = Files.readAllBytes(file.toPath());
                String name = file.getName();

                if(Utils.isHex(bytes) || Utils.isBase64(bytes)) {
                    addTransactionTab(name, file, new String(bytes, StandardCharsets.UTF_8).trim(), contextPsbt);
                } else {
                    addTransactionTab(name, file, bytes, contextPsbt);
                }
            } catch(IOException e) {
                showErrorDialog("Error opening file", e.getMessage());
            } catch(PSBTParseException e) {
                showErrorDialog("Invalid PSBT", e.getMessage());
            } catch(TransactionParseException e) {
                showErrorDialog("Invalid transaction", e.getMessage());
            } catch(Exception e) {
                showErrorDialog("Invalid file", "Cannot recognise the format of the " + file.getName() + " file.");
            }
        }
    }

    public void openTransactionFromText(ActionEvent event) {
        TextAreaDialog dialog = new TextAreaDialog();
        dialog.initOwner(rootStack.getScene().getWindow());
        dialog.setTitle("Open from text");
        dialog.getDialogPane().setHeaderText("Paste a transaction or PSBT:");
        Optional<String> text = dialog.showAndWait();
        if(text.isPresent() && !text.get().isEmpty()) {
            try {
                addTransactionTab(null, null, text.get().trim(), null);
            } catch(PSBTParseException e) {
                showErrorDialog("Invalid PSBT", e.getMessage());
            } catch(TransactionParseException e) {
                showErrorDialog("Invalid transaction", e.getMessage());
            } catch(ParseException e) {
                showErrorDialog("Could not recognise input", e.getMessage());
            } catch(Exception e) {
                log.error("Could not parse pasted transaction or PSBT", e);
                showErrorDialog("Could not recognise input", "The pasted text could not be parsed as a transaction or PSBT.");
            }
        }
    }

    public void openTransactionFromId(ActionEvent event) {
        TransactionIdDialog dialog = new TransactionIdDialog();
        dialog.initOwner(rootStack.getScene().getWindow());
        Optional<Sha256Hash> optionalTxId = dialog.showAndWait();
        if(optionalTxId.isPresent()) {
            Sha256Hash txId = optionalTxId.get();
            ElectrumServer.TransactionReferenceService transactionReferenceService = new ElectrumServer.TransactionReferenceService(Set.of(txId));
            transactionReferenceService.setOnSucceeded(successEvent -> {
                BlockTransaction blockTransaction = transactionReferenceService.getValue().get(txId);
                if(blockTransaction == null) {
                    showErrorDialog("Invalid transaction ID", "A transaction with that ID could not be found.");
                } else {
                    Platform.runLater(() -> {
                        EventManager.get().post(new ViewTransactionEvent(tabs.getScene().getWindow(), blockTransaction));
                    });
                }
            });
            transactionReferenceService.setOnFailed(failEvent -> {
                Platform.runLater(() -> {
                    Throwable e = failEvent.getSource().getException();
                    log.error("Error fetching transaction " + txId.toString(), e);
                    showErrorDialog("Error fetching transaction", "The server returned an error when fetching the transaction. The server response is contained in sparrow.log");
                });
            });
            transactionReferenceService.start();
        }
    }

    public void openTransactionFromQR(ActionEvent event) {
        QRScanDialog qrScanDialog = new QRScanDialog();
        qrScanDialog.initOwner(rootStack.getScene().getWindow());
        Optional<QRScanDialog.Result> optionalResult = qrScanDialog.showAndWait();
        if(optionalResult.isPresent()) {
            QRScanDialog.Result result = optionalResult.get();
            if(result.transaction != null) {
                addTransactionTab(null, null, result.transaction);
            } else if(result.psbt != null) {
                addTransactionTab(null, null, result.psbt);
            } else if(result.exception != null) {
                log.error("Error scanning QR", result.exception);
                showErrorDialog("Error scanning QR", result.exception.getMessage());
            } else {
                AppServices.showErrorDialog("Invalid QR Code", "Cannot parse QR code into a transaction or PSBT");
            }
        }
    }

    public void saveTransaction(ActionEvent event) {
        Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
        TabData tabData = (TabData)selectedTab.getUserData();
        if(tabData.getType() == TabData.TabType.TRANSACTION) {
            TransactionTabData transactionTabData = (TransactionTabData)tabData;
            Transaction transaction = transactionTabData.getTransaction();

            Stage window = new Stage();
            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("Save Transaction");

            String fileName = selectedTab.getText();
            if(fileName != null && !fileName.isEmpty()) {
               if(fileName.endsWith(".psbt")) {
                   fileName = fileName.substring(0, fileName.length() - ".psbt".length());
               }

               if(!fileName.endsWith(".txn")) {
                   fileName += ".txn";
               }

               AppServices.setInitialFileName(fileChooser, fileName);
            }

            AppServices.moveToActiveWindowScreen(window, 800, 450);
            File file = fileChooser.showSaveDialog(window);
            if(file != null) {
                try(PrintWriter writer = new PrintWriter(file, StandardCharsets.UTF_8)) {
                    writer.print(Utils.bytesToHex(transaction.bitcoinSerialize()));
                } catch(IOException e) {
                    log.error("Error saving transaction", e);
                    AppServices.showErrorDialog("Error saving transaction", "Cannot write to " + file.getAbsolutePath());
                }
            }
        }
    }

    public void showTransaction(ActionEvent event) {
        Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
        TabData tabData = (TabData)selectedTab.getUserData();
        if(tabData.getType() == TabData.TabType.TRANSACTION) {
            TransactionTabData transactionTabData = (TransactionTabData) tabData;
            Transaction transaction = transactionTabData.getTransaction();

            try {
                byte[] txBytes = transaction.bitcoinSerialize();
                UR ur = UR.fromBytes(txBytes);
                BBQR bbqr = new BBQR(BBQRType.TXN, txBytes);
                String raw = Utils.bytesToHex(txBytes);
                QRDisplayDialog qrDisplayDialog = new QRDisplayDialog(ur, bbqr, raw, false, false, QREncoding.UR);
                qrDisplayDialog.initOwner(rootStack.getScene().getWindow());
                qrDisplayDialog.showAndWait();
            } catch(Exception e) {
                log.error("Error creating UR", e);
            }
        }
    }

    public void savePSBTBinary(ActionEvent event) {
        savePSBT(false, true);
    }

    public void savePSBTText(ActionEvent event) {
        savePSBT(true, true);
    }

    public void savePSBTBinaryNoXpubs(ActionEvent event) {
        savePSBT(false, false);
    }

    public void savePSBTTextNoXpubs(ActionEvent event) {
        savePSBT(true, false);
    }

    public void savePSBT(boolean asText, boolean includeXpubs) {
        Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
        TabData tabData = (TabData)selectedTab.getUserData();
        if(tabData.getType() == TabData.TabType.TRANSACTION) {
            TransactionTabData transactionTabData = (TransactionTabData)tabData;
            if(!verifyPSBT(transactionTabData.getTransactionData().getSigningWallet(), transactionTabData.getPsbt())) {
                return;
            }

            Stage window = new Stage();
            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("Save PSBT");

            String fileName = selectedTab.getText();
            if(fileName != null && !fileName.isEmpty()) {
                fileName = fileName.replace('/', '_');
                if(!fileName.endsWith(".psbt")) {
                    fileName += ".psbt";
                }

                if(asText) {
                    AppServices.setInitialFileName(fileChooser, fileName, "txt");
                } else {
                    AppServices.setInitialFileName(fileChooser, fileName);
                }
            }

            AppServices.moveToActiveWindowScreen(window, 800, 450);
            File file = fileChooser.showSaveDialog(window);
            if(file != null) {
                if(!asText && !file.getName().toLowerCase(Locale.ROOT).endsWith(".psbt")) {
                    file = new File(file.getAbsolutePath() + ".psbt");
                }

                try(FileOutputStream outputStream = new FileOutputStream(file)) {
                    if(asText) {
                        PrintWriter writer = new PrintWriter(new OutputStreamWriter(outputStream, StandardCharsets.UTF_8));
                        writer.print(transactionTabData.getPsbt().getForExport().toBase64String(includeXpubs));
                        writer.flush();
                    } else {
                        outputStream.write(transactionTabData.getPsbt().getForExport().serialize(includeXpubs, true));
                    }
                } catch(IOException e) {
                    log.error("Error saving PSBT", e);
                    AppServices.showErrorDialog("Error saving PSBT", "Cannot write to " + file.getAbsolutePath());
                }
            }
        }
    }

    public void copyPSBTHex(ActionEvent event) {
        copyPSBT(false);
    }

    public void copyPSBTBase64(ActionEvent event) {
        copyPSBT(true);
    }

    public void copyPSBT(boolean asBase64) {
        Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
        TabData tabData = (TabData)selectedTab.getUserData();
        if(tabData.getType() == TabData.TabType.TRANSACTION) {
            TransactionTabData transactionTabData = (TransactionTabData)tabData;
            if(!verifyPSBT(transactionTabData.getTransactionData().getSigningWallet(), transactionTabData.getPsbt())) {
                return;
            }

            String data = asBase64 ? transactionTabData.getPsbt().getForExport().toBase64String() : transactionTabData.getPsbt().getForExport().toString();

            ClipboardContent content = new ClipboardContent();
            content.putString(data);
            Clipboard.getSystemClipboard().setContent(content);
        }
    }

    public void showPSBT(ActionEvent event) {
        Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
        TabData tabData = (TabData)selectedTab.getUserData();
        if(tabData.getType() == TabData.TabType.TRANSACTION) {
            TransactionTabData transactionTabData = (TransactionTabData)tabData;
            if(!verifyPSBT(transactionTabData.getTransactionData().getSigningWallet(), transactionTabData.getPsbt())) {
                return;
            }

            byte[] psbtBytes = transactionTabData.getPsbt().getForExport().serialize();
            CryptoPSBT cryptoPSBT = new CryptoPSBT(psbtBytes);
            BBQR bbqr = new BBQR(BBQRType.PSBT, psbtBytes);
            QRDisplayDialog qrDisplayDialog = new QRDisplayDialog(cryptoPSBT.toUR(), bbqr, false, true, QREncoding.UR);
            qrDisplayDialog.initOwner(rootStack.getScene().getWindow());
            qrDisplayDialog.show();
        }
    }

    public List<WalletTabData> getOpenWalletTabData() {
        List<WalletTabData> openWalletTabData = new ArrayList<>();

        for(Tab tab : tabs.getTabs()) {
            if(tab.getUserData() instanceof WalletTabData) {
                TabPane subTabs = (TabPane)tab.getContent();
                for(Tab subTab : subTabs.getTabs()) {
                    if(isWalletSubTab(subTab)) {
                        openWalletTabData.add((WalletTabData)subTab.getUserData());
                    }
                }
            }
        }

        return openWalletTabData;
    }

    public Map<Wallet, Storage> getOpenWallets() {
        Map<Wallet, Storage> openWallets = new LinkedHashMap<>();

        for(WalletTabData walletTabData : getOpenWalletTabData()){
            openWallets.put(walletTabData.getWallet(), walletTabData.getStorage());
        }

        return openWallets;
    }

    public void selectTab(Wallet wallet) {
        for(Tab tab : tabs.getTabs()) {
            if(tab.getUserData() instanceof WalletTabData) {
                TabPane subTabs = (TabPane)tab.getContent();
                for(Tab subTab : subTabs.getTabs()) {
                    WalletTabData walletTabData = (WalletTabData)subTab.getUserData();
                    if(walletTabData.getWallet() == wallet && isWalletSubTab(subTab)) {
                        tabs.getSelectionModel().select(tab);
                        subTabs.getSelectionModel().select(subTab);
                    }
                }
            }
        }
    }

    public void renameWallet(ActionEvent event) {
        renameWallet(getSelectedWalletForm());
    }

    public void deleteWallet(ActionEvent event) {
        deleteWallet(getSelectedWalletForm());
    }

    public void closeTab(ActionEvent event) {
        tabs.getTabs().remove(tabs.getSelectionModel().getSelectedItem());
    }

    public void quit(ActionEvent event) {
        try {
            Platform.exit();
        } catch (Exception e) {
            log.error("Error quitting application", e);
        }
    }

    public void openWalletsInNewWindows(ActionEvent event) {
        CheckMenuItem item = (CheckMenuItem)event.getSource();
        Config.get().setOpenWalletsInNewWindows(item.isSelected());
        EventManager.get().post(new OpenWalletsNewWindowsStatusEvent(item.isSelected()));
    }

    public void chunkAddresses(ActionEvent event) {
        CheckMenuItem item = (CheckMenuItem)event.getSource();
        Config.get().setChunkAddresses(item.isSelected());
        if(item.isSelected() && !rootBox.getStyleClass().contains("chunk-addresses")) {
            rootBox.getStyleClass().add("chunk-addresses");
        } else {
            rootBox.getStyleClass().remove("chunk-addresses");
        }
    }

    public void hideEmptyUsedAddresses(ActionEvent event) {
        CheckMenuItem item = (CheckMenuItem)event.getSource();
        Config.get().setHideEmptyUsedAddresses(item.isSelected());
        EventManager.get().post(new HideEmptyUsedAddressesStatusEvent(item.isSelected()));
    }

    public void hideAmounts(ActionEvent event) {
        CheckMenuItem item = (CheckMenuItem)event.getSource();
        Config.get().setHideAmounts(item.isSelected());
        EventManager.get().post(new HideAmountsStatusEvent(item.isSelected()));
    }

    public void linkMobilePush(ActionEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm == null) {
            showErrorDialog("No wallet selected", "Open and select the wallet to push to your phone first.");
            return;
        }

        // pushing always starts from the public side of a linked pair, whichever tab is
        // selected — the linked private wallet travels with it
        Wallet pushWallet = selectedWalletForm.getWallet();
        if(pushWallet.getScriptType() == ScriptType.MWEB) {
            Wallet publicSide = WalletLink.getPublicWallet(pushWallet);
            if(publicSide != null) {
                pushWallet = publicSide;
            }
        }

        try {
            SparrowLinkDialog linkDialog = new SparrowLinkDialog(SparrowLinkDialog.Mode.PUSH, pushWallet);
            linkDialog.initOwner(rootStack.getScene().getWindow());
            linkDialog.showAndWait();
        } catch(java.io.IOException e) {
            log.error("Could not start Sparrow Link", e);
            showErrorDialog("Link with Mobile", e.getMessage());
        }
    }

    public void linkMobileReceive(ActionEvent event) {
        try {
            SparrowLinkDialog linkDialog = new SparrowLinkDialog(SparrowLinkDialog.Mode.RECEIVE, null);
            linkDialog.initOwner(rootStack.getScene().getWindow());
            linkDialog.showAndWait();
        } catch(java.io.IOException e) {
            log.error("Could not start Sparrow Link", e);
            showErrorDialog("Link with Mobile", e.getMessage());
        }
    }

    public void linkMobileLabels(ActionEvent event) {
        // sync against every open, unlocked wallet — the phone matches wallets by
        // master fingerprint, so extra wallets are simply ignored
        List<WalletForm> allWalletForms = new ArrayList<>();
        for(Tab tab : tabs.getTabs()) {
            TabData tabData = (TabData)tab.getUserData();
            if(tabData instanceof WalletTabData) {
                TabPane subTabs = (TabPane)tab.getContent();
                allWalletForms.addAll(subTabs.getTabs().stream().filter(AppController::isWalletSubTab).map(subTab -> ((WalletTabData)subTab.getUserData()).getWalletForm())
                        .filter(walletForm -> walletForm.getWallet().isValid() && !walletForm.isLocked()).collect(Collectors.toList()));
            }
        }

        if(allWalletForms.isEmpty()) {
            showErrorDialog("No wallets", "Open and unlock the wallet(s) to sync labels for first.");
            return;
        }

        try {
            SparrowLinkDialog linkDialog = new SparrowLinkDialog(allWalletForms);
            linkDialog.initOwner(rootStack.getScene().getWindow());
            linkDialog.showAndWait();
        } catch(java.io.IOException e) {
            log.error("Could not start Sparrow Link", e);
            showErrorDialog("Link with Mobile", e.getMessage());
        }
    }

    public void useHdCameraResolution(ActionEvent event) {
        CheckMenuItem item = (CheckMenuItem)event.getSource();
        if(Config.get().getWebcamResolution().isStandardAspect() && item.isSelected()) {
            Config.get().setWebcamResolution(WebcamResolution.HD);
        } else if(Config.get().getWebcamResolution().isWidescreenAspect() && !item.isSelected()) {
            Config.get().setWebcamResolution(WebcamResolution.VGA);
        }
    }

    public void mirrorCameraImage(ActionEvent event) {
        CheckMenuItem item = (CheckMenuItem)event.getSource();
        Config.get().setMirrorCapture(item.isSelected());
    }

    public void showLoadingLog(ActionEvent event) {
        CheckMenuItem item = (CheckMenuItem)event.getSource();
        Config.get().setShowLoadingLog(item.isSelected());
        EventManager.get().post(new LoadingLogChangedEvent(item.isSelected()));
    }

    public void showTxHex(ActionEvent event) {
        CheckMenuItem item = (CheckMenuItem)event.getSource();
        Config.get().setShowTransactionHex(item.isSelected());
        EventManager.get().post(new TransactionTabChangedEvent(tabs.getSelectionModel().getSelectedItem(), item.isSelected()));
    }

    public void setBitcoinUnit(ActionEvent event) {
        MenuItem item = (MenuItem)event.getSource();
        BitcoinUnit unit = (BitcoinUnit)item.getUserData();
        Config.get().setBitcoinUnit(unit);
        EventManager.get().post(new BitcoinUnitChangedEvent(unit));
    }

    public void setUnitFormat(ActionEvent event) {
        MenuItem item = (MenuItem)event.getSource();
        UnitFormat format = (UnitFormat)item.getUserData();
        Config.get().setUnitFormat(format);
        EventManager.get().post(new UnitFormatChangedEvent(format));
    }

    public void preventSleep(ActionEvent event) {
        CheckMenuItem item = (CheckMenuItem)event.getSource();
        Config.get().setPreventSleep(item.isSelected());
        AppServices.get().setPreventSleep(item.isSelected());
    }

    public void restartInHome(ActionEvent event) {
        Args args = getRestartArgs();
        File initialDir = null;
        if(args.dir != null) {
            initialDir = new File(args.dir);
        }

        Stage window = new Stage();
        DirectoryChooser directoryChooser = new DirectoryChooser();
        directoryChooser.setTitle("Choose " + SparrowWallet.APP_NAME + " Home Folder");
        directoryChooser.setInitialDirectory(initialDir == null || !initialDir.exists() ? Storage.getDefaultHome() : initialDir);
        File newHome = directoryChooser.showDialog(window);

        if(newHome != null) {
            args.dir = newHome.getAbsolutePath();
            restart(event, args);
        }
    }

    public void restart(ActionEvent event, Network network) {
        if(System.getProperty(SparrowWallet.JPACKAGE_APP_PATH) == null) {
            throw new IllegalStateException("Property " + SparrowWallet.JPACKAGE_APP_PATH + " is not present");
        }

        Args args = getRestartArgs();
        args.network = network;
        restart(event, args);
    }

    private static Args getRestartArgs() {
        Args args = new Args();
        ProcessHandle.current().info().arguments().ifPresent(argv -> {
            JCommander jCommander = JCommander.newBuilder().addObject(args).acceptUnknownOptions(true).build();
            jCommander.parse(argv);
        });

        return args;
    }

    private void restart(ActionEvent event, Args args) {
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add(System.getProperty(SparrowWallet.JPACKAGE_APP_PATH));
            cmd.addAll(args.toParams());
            final ProcessBuilder builder = new ProcessBuilder(cmd);
            if(OsType.getCurrent() == OsType.UNIX) {
                Map<String, String> env = builder.environment();
                env.remove("LD_LIBRARY_PATH");
            }
            builder.start();
            quit(event);
        } catch(Exception e) {
            log.error("Error restarting application", e);
        }
    }

    public void openFiles(List<File> files) {
        boolean verifyOpened = false;
        for(File file : files) {
            if(isWalletFile(file)) {
                openWalletFile(file, true);
            } else if(isVerifyDownloadFile(file)) {
                if(!verifyOpened) {
                    verifyDownload(new ActionEvent(file, rootStack));
                    verifyOpened = true;
                }
            } else {
                openTransactionFile(file, null);
            }
        }
    }

    private void setServerToggleTooltip(Integer currentBlockHeight) {
        asCoinInFront(currentBlockHeight, height -> {
            Tooltip tooltip = new Tooltip(getServerToggleTooltipText(height));
            tooltip.setShowDuration(Duration.seconds(30));
            tooltip.setWrapText(true);
            tooltip.setMaxWidth(600);
            serverToggle.setTooltip(tooltip);
            paintConnectionLabel(height);
        });
    }

    private void updateConnectionLabel(Integer currentBlockHeight) {
        asCoinInFront(currentBlockHeight, this::paintConnectionLabel);
    }

    /**
     * The toggle's tooltip and the connection label are of the coin in front: its server, its connection, its height. They read these as the
     * thread stands, so painted while the thread stood as another coin they named that coin's server and height beside this window's tab,
     * which was seen with Dingocoin's for some seconds at a time. Here they are painted as the coin in front whatever the thread stands as,
     * with that coin's own height, and the call that came in as another coin is logged with its stack so its source can be found.
     */
    //The last changes of the coin in front, each with its time and the tab that made it. Kept to be said with the two warnings that guard
    //the connection label, so that a log holding either also holds how the window came to the coin it was on
    private final Deque<String> coinChanges = new ArrayDeque<>();

    private void noteCoinChange(com.sparrowwallet.drongo.Coin newCoin, String tabName) {
        coinChanges.addLast(java.time.LocalTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS) + " " + com.sparrowwallet.drongo.Coin.getGlobal() + " to " + newCoin + " by tab " + tabName);
        while(coinChanges.size() > 8) {
            coinChanges.removeFirst();
        }
    }

    private void asCoinInFront(Integer currentBlockHeight, java.util.function.Consumer<Integer> paint) {
        com.sparrowwallet.drongo.Coin frontCoin = com.sparrowwallet.drongo.Coin.getGlobal();
        com.sparrowwallet.drongo.Coin standingCoin = com.sparrowwallet.drongo.Coin.getScoped();
        if(standingCoin == null || standingCoin == frontCoin) {
            paint.accept(currentBlockHeight);
            return;
        }

        log.warn("The connection label was asked for while the thread stood as " + standingCoin + " with " + frontCoin + " in front. Shown for " + frontCoin
                + ". Recent changes of the coin in front: " + coinChanges, new Exception("Call stack"));
        Integer frontHeight = AppServices.getCurrentBlockHeight(frontCoin);
        CoinScoped.inScope(frontCoin, () -> paint.accept(frontHeight));
    }

    /**
     * The status bar's permanent label: "Testnet - online - ssl://host:port (ip) - height", or "- offline -" with the
     * configured server. Test mode switches every coin at once, so the network is always shown, in amber whenever it
     * is not mainnet, to make a test session hard to mistake for a real one. The server is the focused coin's (the
     * connection follows the focused wallet tab).
     */
    private void paintConnectionLabel(Integer currentBlockHeight) {
        if(currentBlockHeight != null) {
            connectionLabelHeight = currentBlockHeight;
        }

        String networkName = Network.get().getName();
        String network = networkName.substring(0, 1).toUpperCase(Locale.ROOT) + networkName.substring(1);
        //The server's full URL (protocol, host, port), not its short display name, so the exact node is visible
        com.sparrowwallet.sparrow.io.Server configured = Config.get().getServer();
        String server = configured == null ? "no server" : configured.getUrl();

        String text;
        if(AppServices.isConnected()) {
            String ip = getConnectedNodeIp(configured);
            text = network + " - online - " + server + (ip != null ? " (" + ip + ")" : "")
                    + (connectionLabelHeight != null ? " - " + String.format(Locale.ROOT, "%,d", connectionLabelHeight) : "");
        } else if(AppServices.isConnecting()) {
            connectionLabelHeight = null;
            text = network + " - connecting - " + server;
        } else {
            connectionLabelHeight = null;
            text = network + " - offline - " + server;
        }

        connectionLabel.setText(text);
        connectionLabel.setStyle(Network.get() == Network.MAINNET ? "" : "-fx-text-fill: #e3a23d; -fx-font-weight: bold;");
    }

    /**
     * The node's IP for the label. An Electrum connection reports it from its open socket. An HTTPS (Esplora) server
     * has no socket here, so its host is resolved once in the background and cached - but never while a proxy or Tor
     * is in use, since that lookup would leave the proxy, and the socket's peer would only be the proxy anyway.
     */
    private String getConnectedNodeIp(com.sparrowwallet.sparrow.io.Server server) {
        if(Config.get().isUseProxy() || AppServices.isTorRunning() || Config.get().requiresInternalTor()
                || (server != null && server.isOnionAddress())) {
            return "via proxy";
        }

        String socketIp = com.sparrowwallet.sparrow.net.ElectrumServer.getConnectedNodeIp();
        if(socketIp != null || server == null) {
            return socketIp;
        }

        String host;
        try {
            host = java.net.URI.create(server.getUrl()).getHost();
        } catch(Exception e) {
            return null;
        }
        if(host == null) {
            return null;
        }

        String cached = resolvedNodeIps.get(host);
        if(cached != null) {
            return cached;
        }

        Thread resolver = new Thread(() -> {
            try {
                resolvedNodeIps.put(host, java.net.InetAddress.getByName(host).getHostAddress());
                Platform.runLater(() -> updateConnectionLabel(null));
            } catch(Exception e) {
                log.debug("Could not resolve " + host, e);
            }
        }, "NodeIpResolver");
        resolver.setDaemon(true);
        resolver.start();
        return null;
    }

    private String getServerToggleTooltipText(Integer currentBlockHeight) {
        if(AppServices.isConnected()) {
            return AppServices.connectedTooltip(null, currentBlockHeight);
        } else if(AppServices.isConnecting()) {
            return "Connecting...";
        }

        return "Disconnected";
    }

    public void newWallet(ActionEvent event) {
        WalletNameDialog dlg = new WalletNameDialog();
        dlg.initOwner(rootStack.getScene().getWindow());
        Optional<WalletNameDialog.NameAndBirthDate> optNameAndBirthDate = dlg.showAndWait();
        if(optNameAndBirthDate.isPresent()) {
            WalletNameDialog.NameAndBirthDate nameAndBirthDate = optNameAndBirthDate.get();
            File walletFile = Storage.getWalletFile(nameAndBirthDate.getName());
            Storage storage = new Storage(walletFile);
            //The segwit default is invalid on chains without segwit - use the legacy equivalent there
            ScriptType scriptType = nameAndBirthDate.getCoin().supports(ScriptType.P2WPKH) ? ScriptType.P2WPKH : ScriptType.P2PKH;
            Wallet wallet = new Wallet(nameAndBirthDate.getName(), PolicyType.SINGLE_HD, scriptType, nameAndBirthDate.getBirthDate());
            wallet.setCoin(nameAndBirthDate.getCoin());
            addWalletTabOrWindow(storage, wallet, false);
        }
    }

    public void openWallet(ActionEvent event) {
        openWallet(false);
    }

    public void openWallet(boolean forceSameWindow) {
        Stage window = new Stage();
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Open Wallet");
        fileChooser.setInitialDirectory(Storage.getWalletsDir());

        AppServices.moveToActiveWindowScreen(window, 800, 450);
        List<File> files = fileChooser.showOpenMultipleDialog(window);
        if(files != null) {
            configureWalletsDir(files);
            for(File file : files) {
                openWalletFile(file, forceSameWindow);
            }
        }
    }

    private static void configureWalletsDir(List<File> files) {
        List<File> parentDirs = files.stream().map(File::getParentFile).distinct().collect(Collectors.toList());
        if(parentDirs.size() == 1 && !Boolean.FALSE.equals(Config.get().getSuggestChangeWalletsDir())) {
            File selectedDir = parentDirs.getFirst();
            boolean sameDir;
            try {
                sameDir = Files.isSameFile(selectedDir.toPath(), Storage.getWalletsDir().toPath());
            } catch(IOException e) {
                sameDir = selectedDir.toPath().normalize().equals(Storage.getWalletsDir().toPath().normalize());
            }
            if(!sameDir) {
                ConfirmationAlert alert = new ConfirmationAlert("Change wallets directory?",
                    "Do you want to configure " + SparrowWallet.APP_NAME + " to use " + selectedDir + " as the default wallets directory?", ButtonType.NO, ButtonType.YES);
                Optional<ButtonType> optType = alert.showAndWait();
                if(optType.isPresent() && optType.get() == ButtonType.YES) {
                    Config.get().setWalletsDir(selectedDir);
                    Config.get().setSuggestChangeWalletsDir(null);
                } else if(alert.isDontAskAgain()) {
                    Config.get().setSuggestChangeWalletsDir(Boolean.FALSE);
                }
            }
        }
    }

    private static boolean isSameFile(File a, File b) {
        try {
            return Files.isSameFile(a.toPath(), b.toPath());
        } catch(IOException e) {
            return a.getAbsoluteFile().equals(b.getAbsoluteFile());
        }
    }

    public void openWalletFile(File file, boolean forceSameWindow) {
        try {
            Storage storage = new Storage(file);
            if(!storage.isEncrypted()) {
                Storage.LoadWalletService loadWalletService = new Storage.LoadWalletService(storage);
                loadWalletService.setExecutor(Storage.LoadWalletService.getSingleThreadedExecutor());
                loadWalletService.setOnSucceeded(workerStateEvent -> {
                    WalletAndKey walletAndKey = loadWalletService.getValue();
                    openWallet(storage, walletAndKey, this, forceSameWindow, new LinkedHashMap<>());
                });
                loadWalletService.setOnFailed(workerStateEvent -> {
                    Throwable exception = workerStateEvent.getSource().getException();
                    if(exception instanceof StorageException) {
                        showErrorDialog("Error Opening Wallet", exception.getMessage());
                    } else if(!attemptImportWallet(file, null)) {
                        log.error("Error opening wallet", exception);
                        showErrorDialog("Error Opening Wallet", exception.getMessage() == null || exception.getMessage().contains("Expected BEGIN_OBJECT") ? "Unsupported wallet file format." : exception.getMessage());
                    }
                });
                loadWalletService.start();
            } else {
                WalletPasswordDialog dlg = new WalletPasswordDialog(storage.getWalletName(null), WalletPasswordDialog.PasswordRequirement.LOAD);
                dlg.initOwner(rootStack.getScene().getWindow());
                Optional<SecureString> optionalPassword = dlg.showAndWait();
                if(optionalPassword.isEmpty()) {
                    return;
                }

                SecureString password = optionalPassword.get();
                Storage.LoadWalletService loadWalletService = new Storage.LoadWalletService(storage, password);
                loadWalletService.setOnSucceeded(workerStateEvent -> {
                    EventManager.get().post(new StorageEvent(storage.getWalletId(null), TimedEvent.Action.END, "Done"));
                    WalletAndKey walletAndKey = loadWalletService.getValue();
                    openWallet(storage, walletAndKey, this, forceSameWindow, new LinkedHashMap<>());
                });
                loadWalletService.setOnFailed(workerStateEvent -> {
                    EventManager.get().post(new StorageEvent(storage.getWalletId(null), TimedEvent.Action.END, "Failed"));
                    Throwable exception = loadWalletService.getException();
                    if(exception instanceof InvalidPasswordException) {
                        Optional<ButtonType> optResponse = showErrorDialog("Invalid Password", "The wallet password was invalid. Try again?", ButtonType.CANCEL, ButtonType.OK);
                        if(optResponse.isPresent() && optResponse.get().equals(ButtonType.OK)) {
                            Platform.runLater(() -> openWalletFile(file, forceSameWindow));
                        }
                    } else {
                        if(exception instanceof StorageException) {
                            showErrorDialog("Error Opening Wallet", exception.getMessage());
                        } else if(!attemptImportWallet(file, password)) {
                            log.error("Error Opening Wallet", exception);
                            showErrorDialog("Error Opening Wallet", exception.getMessage() == null || exception.getMessage().contains("Expected BEGIN_OBJECT") ? "Unsupported wallet file format." : exception.getMessage());
                        }
                    }
                    password.clear();
                });
                EventManager.get().post(new StorageEvent(storage.getWalletId(null), TimedEvent.Action.START, "Decrypting wallet..."));
                loadWalletService.start();
            }
        } catch(Exception e) {
            if(e instanceof IOException && e.getMessage() != null && e.getMessage().startsWith("The process cannot access the file because another process has locked")) {
                log.error("Error opening wallet", e);
                showErrorDialog("Error Opening Wallet", "The wallet file is locked. Is another instance of " + SparrowWallet.APP_NAME + " already running?");
            } else if(!attemptImportWallet(file, null)) {
                log.error("Error opening wallet", e);
                showErrorDialog("Error Opening Wallet", e.getMessage() == null ? "Unsupported file format" : e.getMessage());
            }
        }
    }

    private void openWallet(Storage storage, WalletAndKey walletAndKey, AppController appController, boolean forceSameWindow, Map<Wallet, KeysLockedException> lockedAccounts) {
        try {
            storage.restorePublicKeysFromSeed(walletAndKey.getWallet(), walletAndKey.getKey());
            boolean litVmLocked = walletAndKey.getWallet().isMasterWallet() && LitVmLinks.isLocked(walletAndKey.getWallet(), walletAndKey.getKey());
            try {
                walletAndKey.getWallet().checkWallet();
            } catch(InvalidWalletException e) {
                throw new IllegalStateException("Wallet file is not valid: " + e.getMessage());
            }
            if(walletAndKey.getWallet().isMasterWallet()) {
                //If this program already shows this file in a window, opening it again would leave a second connection to the file,
                //and a later password change could not replace the file while that second connection held it. Bring the open window
                //forward, select the wallet, and close this just-loaded connection instead of adding a duplicate. The file is matched
                //by itself (link and letter case resolved), not by the wallet id, which is built from the path text. A renamed or new
                //file matches no open window, so this does not fire.
                Window existingWindow = AppServices.get().getWindowForWalletFile(storage.getWalletFile());
                if(existingWindow instanceof Stage existingStage) {
                    existingStage.toFront();
                    //Select the tab with the open wallet's OWN wallet and storage: its id is built from its own path, so the
                    //just-loaded one at a link or other letters would find neither its id nor its path
                    WalletTabData existingData = AppServices.get().getOpenWalletDataForFile(storage.getWalletFile());
                    if(existingData != null) {
                        EventManager.get().post(new ViewWalletEvent(existingWindow, existingData.getWallet(), existingData.getStorage()));
                    }
                    storage.close();
                    return;
                }
            }
            AppController walletAppController = appController.addWalletTabOrWindow(storage, walletAndKey.getWallet(), forceSameWindow);
            for(Map.Entry<WalletAndKey, Storage> entry : walletAndKey.getChildWallets().entrySet()) {
                openWallet(entry.getValue(), entry.getKey(), walletAppController, true, lockedAccounts);
            }
            if(walletAndKey.getWallet().isMasterWallet()) {
                Platform.runLater(() -> selectTab(walletAndKey.getWallet()));
                if(!lockedAccounts.isEmpty()) {
                    Platform.runLater(() -> showErrorDialog(KeysLockedException.TITLE, KeysLockedException.getMissingMessage(walletAndKey.getWallet(), lockedAccounts)));
                }
                if(litVmLocked) {
                    Platform.runLater(() -> showErrorDialog(LitVmLinks.LOCKED_TITLE, LitVmLinks.LOCKED));
                }
            }
        } catch(KeysLockedException e) {
            log.error("Error opening wallet, keys locked", e);
            if(walletAndKey.getWallet().isMasterWallet()) {
                storage.close();
                Platform.runLater(() -> showErrorDialog(KeysLockedException.TITLE, KeysLockedException.getNotOpenedMessage(storage.getWalletName(null), walletAndKey.getWallet(), e)));
            } else {
                lockedAccounts.put(walletAndKey.getWallet(), e);
            }
        } catch(Exception e) {
            log.error("Error opening wallet", e);
            //Close the just-loaded connection BEFORE the dialog, which waits for the user: if the open failed before this file
            //reached a window (an invalid wallet, for one), the connection would otherwise linger open all that time and block a
            //later password change. A connection a window already holds is left for that window.
            if(walletAndKey.getWallet().isMasterWallet() && AppServices.get().getOpenWallets().values().stream().noneMatch(openStorage -> openStorage == storage)) {
                storage.close();
            }
            showErrorDialog("Error Opening Wallet", e.getMessage());
        } finally {
            walletAndKey.clear();
        }
    }

    public void importWallet(ActionEvent event) {
        List<WalletForm> selectedWalletForms = getSelectedWalletForms().stream().filter(walletForm -> !walletForm.isLocked()).collect(Collectors.toList());
        WalletImportDialog dlg = new WalletImportDialog(selectedWalletForms);
        dlg.initOwner(rootStack.getScene().getWindow());
        Optional<List<Wallet>> optionalWallets = dlg.showAndWait();
        if(optionalWallets.isPresent()) {
            List<Wallet> wallets = optionalWallets.get();

            for(Wallet wallet : wallets) {
                List<WalletTabData> walletTabData = getOpenWalletTabData();
                List<ExtendedKey> xpubs = wallet.getKeystores().stream().map(Keystore::getExtendedPublicKey).filter(Objects::nonNull).collect(Collectors.toList());
                Optional<WalletForm> optNewWalletForm = walletTabData.stream()
                        .map(WalletTabData::getWalletForm)
                        .filter(wf -> wf.getSettingsWalletForm() != null && wf.getSettingsWalletForm().getWallet().getPolicyType() == PolicyType.MULTI_HD &&
                                wf.getSettingsWalletForm().getWallet().getScriptType() == wallet.getScriptType() && !wf.getSettingsWalletForm().getWallet().isValid() &&
                                wf.getSettingsWalletForm().getWallet().getKeystores().stream().map(Keystore::getExtendedPublicKey).anyMatch(xpubs::contains)).findFirst();
                if(optNewWalletForm.isPresent()) {
                    EventManager.get().post(new ExistingWalletImportedEvent(optNewWalletForm.get().getWalletId(), wallet));
                    selectTab(optNewWalletForm.get().getWallet());
                } else if(selectedWalletForms.isEmpty() || wallet != selectedWalletForms.get(0).getWallet()) {
                    addImportedWallet(wallet);
                }
            }
        }
    }

    private boolean attemptImportWallet(File file, SecureString password) {
        List<WalletImport> walletImporters = List.of(new ColdcardSinglesig(), new ColdcardMultisig(),
                new Bip129(),
                new Electrum(),
                new SpecterDesktop(),
                new Descriptor(),
                new CoboVaultSinglesig(), new CoboVaultMultisig(),
                new PassportSinglesig(),
                new KeystoneSinglesig(), new KeystoneMultisig(),
                new CaravanMultisig());
        for(WalletImport importer : walletImporters) {
            if(importer.isDeprecated() && !Config.get().isShowDeprecatedImportExport()) {
                continue;
            }

            try(FileInputStream inputStream = new FileInputStream(file)) {
                if(importer.isEncrypted(file) && password == null) {
                    WalletPasswordDialog dlg = new WalletPasswordDialog(file.getName(), WalletPasswordDialog.PasswordRequirement.LOAD);
                    dlg.initOwner(rootStack.getScene().getWindow());
                    Optional<SecureString> optionalPassword = dlg.showAndWait();
                    if(optionalPassword.isPresent()) {
                        password = optionalPassword.get();
                    }
                }

                Wallet wallet = importer.importWallet(inputStream, password == null ? null: password.asString());
                if(wallet.getName() == null) {
                    wallet.setName(file.getName());
                }
                addImportedWallet(wallet);
                return true;
            } catch(Exception e) {
                //ignore
            }
        }

        return false;
    }

    private void addImportedWallet(Wallet wallet) {
        if(AppServices.disallowAnyInvalidDerivationPaths(wallet)) {
            return;
        }

        //An importer that knows its coin (e.g. Cake Wallet) has set it. Otherwise the keys were derived under the
        //coin active right now - the focused tab's - so record that, rather than leaving the wallet to follow
        //whatever is focused later. The name dialog shows it locked: choosing another coin there would only
        //relabel keys that were derived for this one.
        if(wallet.coin() == null) {
            wallet.setCoin(com.sparrowwallet.drongo.Coin.get());
        }

        try {
            wallet.checkWallet();
        } catch(InvalidWalletException e) {
            showErrorDialog("Error Importing Wallet", "The imported wallet is not valid: " + e.getMessage());
            return;
        }

        WalletNameDialog nameDlg = new WalletNameDialog(wallet.getName(), true, wallet.getPolicyType(), wallet.getBirthDate(), false);
        nameDlg.setFixedCoin(wallet.getCoin());
        nameDlg.initOwner(rootStack.getScene().getWindow());
        Optional<WalletNameDialog.NameAndBirthDate> optNameAndBirthDate = nameDlg.showAndWait();
        if(optNameAndBirthDate.isPresent()) {
            WalletNameDialog.NameAndBirthDate nameAndBirthDate = optNameAndBirthDate.get();
            wallet.setName(nameAndBirthDate.getName());
            wallet.setBirthDate(nameAndBirthDate.getBirthDate());
            if(wallet.getPolicyType() == PolicyType.SINGLE_SP && wallet.getBirthDate() == null) {
                wallet.setBirthDate(new Date());
            }
        } else {
            return;
        }

        //Before an existing wallet is replaced
        if(KeysCheck.isLocked(wallet)) {
            throw new IllegalArgumentException("Imported wallet must be unencrypted");
        }
        if(LitVmLinks.isLocked(wallet, null)) {
            showErrorDialog(LitVmLinks.LOCKED_TITLE, LitVmLinks.LOCKED_AT_IMPORT);
        }

        File walletFile = Storage.getExistingWallet(wallet.getName());
        if(walletFile != null) {
            Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
            alert.initOwner(rootStack.getScene().getWindow());
            AppServices.setStageIcon(alert.getDialogPane().getScene().getWindow());
            alert.setTitle("Existing wallet found");
            alert.setHeaderText("Replace existing wallet?");
            alert.setContentText("Wallet file " + walletFile.getName() + " already exists.\n");
            AppServices.moveToActiveWindowScreen(alert);
            Optional<ButtonType> result = alert.showAndWait();
            if(result.isPresent() && result.get() == ButtonType.CANCEL) {
                return;
            }

            //Close existing wallet first if open
            for(Iterator<Tab> iter = tabs.getTabs().iterator(); iter.hasNext(); ) {
                Tab tab = iter.next();
                if(tab.getUserData() instanceof WalletTabData) {
                    TabPane subTabs = (TabPane)tab.getContent();
                    for(Tab subTab : subTabs.getTabs()) {
                        WalletTabData walletTabData = (WalletTabData)subTab.getUserData();
                        if(isWalletSubTab(subTab) && walletTabData.getStorage().getWalletFile().equals(walletFile)) {
                            iter.remove();
                        }
                    }
                }
            }

            walletFile.delete();
        }

        Storage storage = new Storage(Storage.getWalletFile(wallet.getName()));
        Optional<SecureString> password;
        while(true) {
            WalletPasswordDialog dlg = new WalletPasswordDialog(wallet.getName(), WalletPasswordDialog.PasswordRequirement.UPDATE_NEW);
            dlg.initOwner(rootStack.getScene().getWindow());
            password = dlg.showAndWait();
            //"No Password" is the dialog's default button, so one Enter would store a restored seed unencrypted
            if(password.isPresent() && password.get().length() == 0 && wallet.getKeystores().stream().anyMatch(Keystore::hasSeed)) {
                Optional<ButtonType> optResponse = AppServices.showWarningDialog("No Wallet Password", "This wallet contains its seed words. Without a password they are stored " +
                        "unencrypted on this computer, readable by anything that can read your files.\n\nSave this wallet without a password?", ButtonType.NO, ButtonType.YES);
                if(optResponse.isEmpty() || optResponse.get() != ButtonType.YES) {
                    continue;
                }
            }
            break;
        }
        if(password.isPresent()) {
            saveNewWallet(storage, wallet, password.get());
        }
    }

    /**
     * Saves a new, unencrypted wallet under this password (an empty one stores it without encryption), opens its tab and
     * selects it.
     */
    private void saveNewWallet(Storage storage, Wallet wallet, SecureString password) {
        if(password.length() == 0) {
            //Saving and restoring public keys derive addresses, so scope them to the imported wallet's coin.
            //Only these synchronous sections: no dialog may open inside a scope on the FX thread, since its
            //nested event loop would run unrelated UI work under this coin.
            com.sparrowwallet.drongo.Coin previousCoin = com.sparrowwallet.drongo.Coin.beginScope(wallet.getCoin());
            try {
                storage.setEncryptionPubKey(Storage.NO_PASSWORD_KEY);
                storage.saveWallet(wallet);
                storage.restorePublicKeysFromSeed(wallet, null);
                addWalletTabOrWindow(storage, wallet, false);

                for(Wallet childWallet : wallet.getChildWallets()) {
                    storage.saveWallet(childWallet);
                    storage.restorePublicKeysFromSeed(childWallet, null);
                    addWalletTabOrWindow(storage, childWallet, false);
                }
                Platform.runLater(() -> selectTab(wallet));
            } catch(IOException | StorageException | MnemonicException e) {
                log.error("Error saving imported wallet", e);
            } finally {
                com.sparrowwallet.drongo.Coin.endScope(previousCoin);
            }
        } else {
            keyDerivationService = new Storage.KeyDerivationService(storage, password);
            keyDerivationService.setOnSucceeded(workerStateEvent -> {
                EventManager.get().post(new StorageEvent(Storage.getWalletFile(wallet.getName()).getAbsolutePath(), TimedEvent.Action.END, "Done"));
                ECKey encryptionFullKey = keyDerivationService.getValue();
                Key key = null;

                com.sparrowwallet.drongo.Coin previousCoin = com.sparrowwallet.drongo.Coin.beginScope(wallet.getCoin());
                try {
                    ECKey encryptionPubKey = ECKey.fromPublicOnly(encryptionFullKey);
                    key = new Key(encryptionFullKey.getPrivKeyBytes(), storage.getKeyDeriver().getSalt(), EncryptionType.Deriver.ARGON2);
                    wallet.encrypt(key);
                    storage.setEncryptionPubKey(encryptionPubKey);
                    storage.saveWallet(wallet);
                    storage.restorePublicKeysFromSeed(wallet, key);
                    addWalletTabOrWindow(storage, wallet, false);

                    for(Wallet childWallet : wallet.getChildWallets()) {
                        if(!childWallet.isNested()) {
                            childWallet.encrypt(key);
                        }
                        storage.saveWallet(childWallet);
                        storage.restorePublicKeysFromSeed(childWallet, key);
                        addWalletTabOrWindow(storage, childWallet, false);
                    }
                    Platform.runLater(() -> selectTab(wallet));
                } catch(IOException | StorageException | MnemonicException e) {
                    log.error("Error saving imported wallet", e);
                    //Outside the coin scope: no dialog opens inside one on the FX thread
                    Platform.runLater(() -> showErrorDialog("Error Importing Wallet", e.getMessage()));
                } finally {
                    com.sparrowwallet.drongo.Coin.endScope(previousCoin);
                    if(key != null) {
                        key.clear();
                    }
                    keyDerivationService = null;
                }
            });
            keyDerivationService.setOnFailed(workerStateEvent -> {
                EventManager.get().post(new StorageEvent(Storage.getWalletFile(wallet.getName()).getAbsolutePath(), TimedEvent.Action.END, "Failed"));
                showErrorDialog("Error encrypting wallet", keyDerivationService.getException().getMessage());
                keyDerivationService = null;
            });
            EventManager.get().post(new StorageEvent(Storage.getWalletFile(wallet.getName()).getAbsolutePath(), TimedEvent.Action.START, "Encrypting wallet..."));
            keyDerivationService.start();
        }
    }

    /**
     * Makes a wallet for another coin from the selected wallet's seed, inside the app: the words are not shown or typed.
     * The new file takes the source wallet's password, the one just typed to unlock the seed.
     */
    public void addCoinWallet(ActionEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm == null) {
            showErrorDialog("No wallet selected", "Open and select the wallet whose seed the new wallet will use first.");
            return;
        }

        Wallet masterWallet = selectedWalletForm.getMasterWallet();
        String refusal = SameSeedCoinWallets.refusal(masterWallet);
        if(refusal != null) {
            showErrorDialog("Cannot add wallet", refusal);
            return;
        }

        List<com.sparrowwallet.drongo.Coin> coins = SameSeedCoinWallets.targets(masterWallet);
        if(coins.isEmpty()) {
            showErrorDialog("Cannot add wallet", "There is no other coin on this network.");
            return;
        }

        WalletNameDialog nameDlg = new WalletNameDialog("", false, PolicyType.SINGLE_HD, null, false);
        nameDlg.setCoinChoices(coins);
        nameDlg.getDialogPane().setHeaderText("New wallet from the seed of " + masterWallet.getName() + ".\nEnter its name and choose its coin:");
        nameDlg.initOwner(rootStack.getScene().getWindow());
        Optional<WalletNameDialog.NameAndBirthDate> optName = nameDlg.showAndWait();
        if(optName.isEmpty()) {
            return;
        }

        String name = optName.get().getName();
        com.sparrowwallet.drongo.Coin coin = optName.get().getCoin();
        Date birthDate = optName.get().getBirthDate();
        //Never over an existing file: the name dialog refuses one too
        if(Storage.getExistingWallet(name) != null) {
            showErrorDialog("Cannot add wallet", "A wallet named " + name + " already exists.");
            return;
        }

        Wallet copy = masterWallet.copy();
        if(!KeysCheck.isLocked(copy)) {
            //No password on the source: the copy shares its words, so it is only read and not cleared
            Wallet coinWallet = deriveCoinWallet(copy, coin, name, birthDate);
            if(coinWallet != null) {
                saveNewWallet(new Storage(Storage.getWalletFile(name)), coinWallet, new SecureString(""));
            }
            return;
        }

        WalletPasswordDialog dlg = new WalletPasswordDialog(masterWallet.getName(), WalletPasswordDialog.PasswordRequirement.LOAD);
        dlg.initOwner(rootStack.getScene().getWindow());
        Optional<SecureString> password = dlg.showAndWait();
        if(password.isEmpty()) {
            return;
        }

        //The decrypt service clears the password it is given
        SecureString newWalletPassword = new SecureString(password.get());
        String walletId = selectedWalletForm.getWalletId();
        coinWalletDecryptService = new Storage.DecryptWalletService(selectedWalletForm.getStorage(), copy, password.get());
        coinWalletDecryptService.setOnSucceeded(workerStateEvent -> {
            EventManager.get().post(new StorageEvent(walletId, TimedEvent.Action.END, "Done"));
            Wallet decryptedWallet = coinWalletDecryptService.getValue();
            coinWalletDecryptService = null;
            Wallet coinWallet;
            try {
                coinWallet = deriveCoinWallet(decryptedWallet, coin, name, birthDate);
            } finally {
                decryptedWallet.clearPrivate();
            }

            if(coinWallet == null || Storage.getExistingWallet(name) != null) {
                newWalletPassword.clear();
                return;
            }
            saveNewWallet(new Storage(Storage.getWalletFile(name)), coinWallet, newWalletPassword);
        });
        coinWalletDecryptService.setOnFailed(workerStateEvent -> {
            EventManager.get().post(new StorageEvent(walletId, TimedEvent.Action.END, "Failed"));
            Throwable exception = coinWalletDecryptService.getException();
            coinWalletDecryptService = null;
            newWalletPassword.clear();
            log.warn("Could not unlock the wallet to add a wallet for " + coin, exception);
            showErrorDialog(KeysLockedException.getTitle(exception), exception instanceof KeyCrypterException ? "Incorrect password. Nothing was created." : exception.getMessage());
        });
        EventManager.get().post(new StorageEvent(walletId, TimedEvent.Action.START, "Decrypting wallet..."));
        coinWalletDecryptService.start();
    }

    /** The new wallet, or null after telling the user why it could not be made. */
    private Wallet deriveCoinWallet(Wallet decryptedSource, com.sparrowwallet.drongo.Coin coin, String name, Date birthDate) {
        try {
            Wallet coinWallet = SameSeedCoinWallets.derive(decryptedSource, coin, name);
            coinWallet.setBirthDate(birthDate);
            return coinWallet;
        } catch(RuntimeException e) {
            log.error("Error adding wallet for " + coin, e);
            showErrorDialog("Cannot add wallet", e.getMessage());
            return null;
        }
    }

    public void exportWallet(ActionEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null) {
            WalletExportDialog dlg = new WalletExportDialog(selectedWalletForm, getSelectedWalletForms());
            dlg.initOwner(rootStack.getScene().getWindow());
            Optional<Wallet> wallet = dlg.showAndWait();
            if(wallet.isPresent()) {
                //Successful export
            }
        }
    }

    public void openSettings(ActionEvent event) {
        openSettings(SettingsGroup.GENERAL);
    }

    public void openServerSettings(ActionEvent event) {
        openSettings(SettingsGroup.SERVER);
    }

    private void openSettings(SettingsGroup settingsGroup) {
        SettingsDialog settingsDialog = new SettingsDialog(settingsGroup);
        settingsDialog.initOwner(rootStack.getScene().getWindow());
        settingsDialog.showAndWait();
        configureSwitchServer();
        serverToggle.setDisable(!Config.get().hasServer());
    }

    public void signVerifyMessage(ActionEvent event) {
        MessageSignDialog messageSignDialog = null;
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null && !selectedWalletForm.isLocked()) {
            Wallet wallet = selectedWalletForm.getWallet();
            if(wallet.getPolicyType() == PolicyType.SINGLE_HD || wallet.getPolicyType() == PolicyType.SINGLE_SP) {
                //Can sign and verify
                messageSignDialog = new MessageSignDialog(wallet);
            }
        }

        if(messageSignDialog == null) {
            //Can verify only
            messageSignDialog = new MessageSignDialog();
        }

        messageSignDialog.initOwner(rootStack.getScene().getWindow());
        messageSignDialog.showAndWait();
    }

    public void litVmTestnet(ActionEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm == null) {
            AppServices.showErrorDialog("No Wallet Open", "Open a Litecoin wallet to link a LitVM account to it.");
            return;
        }

        Wallet masterWallet = selectedWalletForm.getWallet().isMasterWallet() ? selectedWalletForm.getWallet() : selectedWalletForm.getWallet().getMasterWallet();
        if(masterWallet.getLitVmLink() != null) {
            Tab walletTab = getMasterWalletTab(masterWallet);
            if(walletTab != null) {
                TabPane subTabs = (TabPane)walletTab.getContent();
                Tab litVmSubTab = getLitVmSubTab(subTabs);
                if(litVmSubTab != null) {
                    subTabs.getSelectionModel().select(litVmSubTab);
                }
            }
            return;
        }

        if(!LitVmLinkDialog.canLink(masterWallet)) {
            AppServices.showErrorDialog("LitVM Needs a Litecoin Wallet", "LitVM is linked to a Litecoin wallet and shown as a LitVM sub-tab under it. Select a Litecoin (non-MWEB) wallet first.");
            return;
        }

        LitVmLinkDialog.link(masterWallet, selectedWalletForm.getStorage(), rootStack.getScene().getWindow());
    }

    public void sendToMany(ActionEvent event) {
        sendToMany(Collections.emptyList());
    }

    private void sendToMany(List<Payment> initialPayments) {
        if(sendToManyDialog != null) {
            Stage stage = (Stage)sendToManyDialog.getDialogPane().getScene().getWindow();
            stage.setAlwaysOnTop(true);
            stage.setAlwaysOnTop(false);
            return;
        }

        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null) {
            Wallet wallet = selectedWalletForm.getWallet();
            BitcoinUnit bitcoinUnit = Config.get().getBitcoinUnit();
            if(bitcoinUnit == BitcoinUnit.AUTO) {
                bitcoinUnit = wallet.getAutoUnit();
            }

            sendToManyDialog = new SendToManyDialog(wallet, bitcoinUnit, Config.get().getUnitFormat(), initialPayments);
            sendToManyDialog.initModality(Modality.NONE);
            Optional<List<Payment>> optPayments = sendToManyDialog.showAndWait();
            sendToManyDialog = null;
            optPayments.ifPresent(payments -> {
                if(!payments.isEmpty()) {
                    EventManager.get().post(new SendActionEvent(wallet, new ArrayList<>(wallet.getSpendableUtxos().keySet())));
                    Platform.runLater(() -> EventManager.get().post(new SendPaymentsEvent(wallet, payments)));
                }
            });
        }
    }

    public void sweepPrivateKey(ActionEvent event) {
        Wallet wallet = null;
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null && selectedWalletForm.getWallet().isValid() && !selectedWalletForm.isLocked()) {
            wallet = selectedWalletForm.getWallet();
        }

        PrivateKeySweepDialog dialog = new PrivateKeySweepDialog(wallet);
        dialog.initOwner(rootStack.getScene().getWindow());
        Optional<Transaction> optTransaction = dialog.showAndWait();
        optTransaction.ifPresent(transaction -> addTransactionTab(null, null, transaction));
    }

    public void showPayNym(ActionEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null) {
            PayNymDialog payNymDialog = new PayNymDialog(selectedWalletForm.getWalletId());
            payNymDialog.initOwner(rootStack.getScene().getWindow());
            payNymDialog.showAndWait();
        }
    }

    public void verifyDownload(ActionEvent event) {
        if(downloadVerifierDialog != null) {
            Stage stage = (Stage)downloadVerifierDialog.getDialogPane().getScene().getWindow();
            stage.setAlwaysOnTop(true);
            stage.setAlwaysOnTop(false);
            if(event.getSource() instanceof File file) {
                downloadVerifierDialog.setInitialFile(file);
                downloadVerifierDialog.setSignatureFile(file);
            }
            return;
        }

        downloadVerifierDialog = new DownloadVerifierDialog(event.getSource() instanceof File file ? file : null);
        downloadVerifierDialog.initOwner(rootStack.getScene().getWindow());
        downloadVerifierDialog.showAndWait();
        downloadVerifierDialog = null;
    }

    public void minimizeToTray(ActionEvent event) {
        AppServices.get().minimizeStage((Stage)tabs.getScene().getWindow());
    }

    public void lockWallet(ActionEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null) {
            EventManager.get().post(new WalletLockEvent(selectedWalletForm.getMasterWallet()));
        }
    }

    public void lockWallets(ActionEvent event) {
        for(Tab tab : tabs.getTabs()) {
            TabData tabData = (TabData)tab.getUserData();
            if(tabData instanceof WalletTabData walletTabData) {
                if(!walletTabData.getWalletForm().isLocked()) {
                    EventManager.get().post(new WalletLockEvent(walletTabData.getWalletForm().getMasterWallet()));
                }
            }
        }
    }

    private boolean allWalletsLocked(Wallet lockingWallet) {
        for(Tab tab : tabs.getTabs()) {
            TabData tabData = (TabData)tab.getUserData();
            if(tabData instanceof WalletTabData walletTabData && walletTabData.getWallet() != lockingWallet && !walletTabData.getWalletForm().isLocked()) {
                return false;
            }
        }

        return true;
    }

    public void searchWallet(ActionEvent event) {
        Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
        if(selectedTab != null) {
            TabData tabData = (TabData) selectedTab.getUserData();
            if(tabData instanceof WalletTabData) {
                TabPane subTabs = (TabPane) selectedTab.getContent();
                List<WalletForm> walletForms = subTabs.getTabs().stream().filter(AppController::isWalletSubTab).map(subTab -> ((WalletTabData)subTab.getUserData()).getWalletForm()).collect(Collectors.toList());
                if(!walletForms.isEmpty()) {
                    searchWallets(walletForms);
                }
            }
        }
    }

    public void searchAllWallets(ActionEvent event) {
        List<WalletForm> allWalletForms = new ArrayList<>();
        for(Tab tab : tabs.getTabs()) {
            TabData tabData = (TabData)tab.getUserData();
            if(tabData instanceof WalletTabData) {
                TabPane subTabs = (TabPane)tab.getContent();
                allWalletForms.addAll(subTabs.getTabs().stream().filter(AppController::isWalletSubTab).map(subTab -> ((WalletTabData)subTab.getUserData()).getWalletForm())
                        .filter(walletForm -> walletForm.getWallet().isValid() && !walletForm.isLocked()).collect(Collectors.toList()));
            }
        }

        if(allWalletForms.isEmpty()) {
            showErrorDialog("No wallets", "There are no open and unlocked wallets to search.");
        } else {
            searchWallets(allWalletForms);
        }
    }

    private void searchWallets(List<WalletForm> walletForms) {
        if(searchWalletDialog != null) {
            if(!searchWalletDialog.getWalletForms().equals(walletForms)) {
                searchWalletDialog.close();
            } else {
                Stage stage = (Stage)searchWalletDialog.getDialogPane().getScene().getWindow();
                stage.setAlwaysOnTop(true);
                stage.setAlwaysOnTop(false);
                return;
            }
        }

        Platform.runLater(() -> {
            searchWalletDialog = new SearchWalletDialog(walletForms);
            searchWalletDialog.initModality(Modality.NONE);
            Optional<Entry> optEntry = searchWalletDialog.showAndWait();
            if(optEntry.isPresent()) {
                Entry entry = optEntry.get();
                EventManager.get().post(new FunctionActionEvent(entry.getWalletFunction(), entry.getWallet()));
                Platform.runLater(() -> EventManager.get().post(new SelectEntryEvent(entry)));
            }
            searchWalletDialog = null;
        });
    }

    public void showAllWalletsSummary(ActionEvent event) {
        List<List<WalletForm>> allWalletForms = new ArrayList<>();
        for(Tab tab : tabs.getTabs()) {
            if(tab.getUserData() instanceof WalletTabData) {
                TabPane subTabs = (TabPane)tab.getContent();
                allWalletForms.add(subTabs.getTabs().stream().filter(AppController::isWalletSubTab).map(subTab -> ((WalletTabData)subTab.getUserData()).getWalletForm())
                        .filter(walletForm -> walletForm.getWallet().isValid() && !walletForm.isLocked()).collect(Collectors.toList()));
            }
        }

        if(allWalletForms.isEmpty() || allWalletForms.stream().allMatch(List::isEmpty)) {
            showErrorDialog("No wallets", "There are no open and unlocked wallets to summarize.");
        } else {
            WalletSummaryDialog walletSummaryDialog = new WalletSummaryDialog(allWalletForms);
            walletSummaryDialog.initOwner(rootStack.getScene().getWindow());
            walletSummaryDialog.showAndWait();
        }
    }

    //Go To and its shortcuts select a wallet function without tabbing back through the current one
    public void goToFunction(ActionEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null && event.getSource() instanceof MenuItem item) {
            EventManager.get().post(new FunctionShortcutEvent(Function.valueOf((String)item.getUserData()), selectedWalletForm.getWallet()));
        }
    }

    public void showWalletSummary(ActionEvent event) {
        Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
        if(selectedTab != null) {
            TabData tabData = (TabData) selectedTab.getUserData();
            if(tabData instanceof WalletTabData) {
                TabPane subTabs = (TabPane) selectedTab.getContent();
                List<WalletForm> walletForms = subTabs.getTabs().stream().filter(AppController::isWalletSubTab).map(subTab -> ((WalletTabData)subTab.getUserData()).getWalletForm()).collect(Collectors.toList());
                if(!walletForms.isEmpty()) {
                    WalletSummaryDialog walletSummaryDialog = new WalletSummaryDialog(List.of(walletForms));
                    walletSummaryDialog.initOwner(rootStack.getScene().getWindow());
                    walletSummaryDialog.showAndWait();
                }
            }
        }
    }

    public void refreshWallet(ActionEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null) {
            Wallet wallet = selectedWalletForm.getWallet();
            Wallet pastWallet = wallet.copy();
            wallet.clearHistory();
            AppServices.clearTransactionHistoryCache(wallet);
            EventManager.get().post(new WalletHistoryClearedEvent(wallet, pastWallet, selectedWalletForm.getWalletId()));
        }
    }

    public AppController addWalletTabOrWindow(Storage storage, Wallet wallet, boolean forceSameWindow) {
        Window existingWalletWindow = AppServices.get().getWindowForWallet(storage.getWalletId(wallet));
        if(existingWalletWindow instanceof Stage) {
            Stage existingWalletStage = (Stage)existingWalletWindow;
            existingWalletStage.toFront();

            EventManager.get().post(new ViewWalletEvent(existingWalletWindow, wallet, storage));
            return this;
        }

        if(!forceSameWindow && Config.get().isOpenWalletsInNewWindows() && !getOpenWallets().isEmpty()) {
            Stage stage = new Stage();
            AppController appController = AppServices.newAppWindow(stage);
            stage.toFront();
            stage.setX(AppServices.get().getWalletWindowMaxX() + 30);
            appController.addWalletTab(storage, wallet);
            return appController;
        } else {
            addWalletTab(storage, wallet);
            return this;
        }
    }

    public void addWalletTab(Storage storage, Wallet wallet) {
        //Build the tab UI under this wallet's coin so script types and addresses resolve on its own chain,
        //before tab selection makes it the active coin (see Coin.beginScope).
        com.sparrowwallet.drongo.Coin previousCoin = com.sparrowwallet.drongo.Coin.beginScope(wallet.getCoin());
        try {
            doAddWalletTab(storage, wallet);
        } finally {
            com.sparrowwallet.drongo.Coin.endScope(previousCoin);
        }
    }

    private void doAddWalletTab(Storage storage, Wallet wallet) {
        if(wallet.isMasterWallet()) {
            //A separately-seeded MWEB (private) wallet linked to an already-open public wallet is shown as a sub-tab
            //under that public wallet (in a distinct colour) rather than as its own top-level tab
            if(isLinkedForeignMweb(wallet, storage)) {
                Tab publicWalletTab = getWalletTabForId(Config.get().getPublicWalletIdForMwebWalletId(storage.getWalletId(wallet)));
                if(publicWalletTab != null) {
                    TabPane publicSubTabs = (TabPane)publicWalletTab.getContent();
                    subTabsVisible = true;
                    addWalletSubTab(publicSubTabs, storage, wallet);
                    setSubTabsVisible(publicSubTabs, true);
                    tabs.getSelectionModel().select(publicWalletTab);
                    EventManager.get().post(new WalletOpenedEvent(storage, wallet));
                    return;
                }
            }

            String name = storage.getWalletName(wallet);
            if(!name.equals(wallet.getName())) {
                wallet.setName(name);
            }
            Tab tab = new Tab(name);
            WalletIcon walletIcon = new WalletIcon(storage, wallet);
            walletIcon.setOpacity(TAB_LABEL_GRAPHIC_OPACITY_ACTIVE);
            tab.setGraphic(walletIcon);
            tab.setClosable(true);

            TabPane subTabs = new TabPane();
            subTabs.setSide(Side.LEFT);
            setSubTabsVisible(subTabs, areSubTabsVisible());
            subTabs.rotateGraphicProperty().set(true);
            tab.setContent(subTabs);

            WalletForm walletForm = addWalletSubTab(subTabs, storage, wallet);
            if(wallet.getLitVmLink() != null) {
                addLitVmSubTab(subTabs, walletForm, false);
            }
            TabData tabData = new WalletTabData(TabData.TabType.WALLET, walletForm);
            tab.setUserData(tabData);
            tab.setContextMenu(getTabContextMenu(tab));
            walletForm.lockedProperty().addListener((observable, oldValue, newValue) -> {
                setSubTabsVisible(subTabs, !newValue && areSubTabsVisible());
            });

            subTabs.getSelectionModel().selectedItemProperty().addListener((observable, old_val, selectedTab) -> {
                if(selectedTab != null) {
                    EventManager.get().post(new WalletTabSelectedEvent(tab));
                }
            });

            subTabs.getTabs().addListener((ListChangeListener<Tab>) c -> {
                if(c.next() && (c.wasAdded() || c.wasRemoved())) {
                    EventManager.get().post(new OpenWalletsEvent(tabs.getScene().getWindow(), getOpenWalletTabData()));
                }
            });

            tabs.getTabs().add(tab);
            tabs.getSelectionModel().select(tab);
            //Focus goes to the new tab rather than falling to the status bar from the view the wallet was opened from
            Platform.runLater(tabs::requestFocus);

            File oldWalletFile = renamedWallets.remove(storage.getWalletFile());
            if(oldWalletFile != null) {
                Storage oldStorage = new Storage(oldWalletFile);
                oldStorage.renameBackups(storage);
                deleteStorage(oldStorage, false);
            }

            //If a separately-seeded MWEB wallet linked to this public wallet is already open as its own tab, nest it here
            nestLinkedMwebWalletIfOpen(storage, wallet, tab);
        } else {
            for(Tab walletTab : tabs.getTabs()) {
                TabData tabData = (TabData)walletTab.getUserData();
                if(tabData instanceof WalletTabData) {
                    WalletTabData walletTabData = (WalletTabData)tabData;
                    if(walletTabData.getWallet() == wallet.getMasterWallet()) {
                        if(wallet.isNested()) {
                            WalletForm walletForm = new WalletForm(storage, wallet);
                            EventManager.get().register(walletForm);
                            walletTabData.getWalletForm().getNestedWalletForms().add(walletForm);
                        } else {
                            TabPane subTabs = (TabPane)walletTab.getContent();
                            addWalletSubTab(subTabs, storage, wallet);
                            Tab masterTab = subTabs.getTabs().stream().filter(tab -> isWalletSubTab(tab) && ((WalletTabData)tab.getUserData()).getWallet().isMasterWallet()).findFirst().orElse(subTabs.getTabs().get(0));
                            Label masterLabel = (Label)masterTab.getGraphic();
                            masterLabel.setText(wallet.getMasterWallet().getLabel() != null ? wallet.getMasterWallet().getLabel() : wallet.getMasterWallet().getAutomaticName());
                            Platform.runLater(() -> {
                                setSubTabsVisible(subTabs, true);
                            });
                        }
                    }
                }
            }
        }

        EventManager.get().post(new WalletOpenedEvent(storage, wallet));
    }

    private void setSubTabsVisible(TabPane subTabs, boolean visible) {
        if(visible) {
            subTabs.getStyleClass().remove("master-only");
            if(!subTabs.getStyleClass().contains("wallet-subtabs")) {
                subTabs.getStyleClass().add("wallet-subtabs");
            }
        } else {
            if(!subTabs.getStyleClass().contains("master-only")) {
                subTabs.getStyleClass().add("master-only");
            }
            subTabs.getStyleClass().remove("wallet-subtabs");
        }
    }

    private void setSubTabsVisible(boolean visible) {
        for(Tab tab : tabs.getTabs()) {
            TabData tabData = (TabData) tab.getUserData();
            if(tabData instanceof WalletTabData) {
                setSubTabsVisible((TabPane)tab.getContent(), visible);
            }
        }
    }

    private boolean areSubTabsVisible() {
        if(subTabsVisible) {
            return true;
        }

        for(Map.Entry<Wallet, Storage> entry : AppServices.get().getOpenWallets().entrySet()) {
            if(entry.getKey().getChildWallets().stream().anyMatch(childWallet -> !childWallet.isNested()) || isLinkedForeignMweb(entry.getKey(), entry.getValue())
                    || entry.getKey().getLitVmLink() != null) {
                subTabsVisible = true;
                return true;
            }
        }

        return false;
    }

    public WalletForm addWalletSubTab(TabPane subTabs, Storage storage, Wallet wallet) {
        try {
            Tab subTab = new Tab();
            subTab.setClosable(false);
            if(isLinkedForeignMweb(wallet, storage)) {
                subTab.getStyleClass().add("linked-seed");
            }
            String label = wallet.getLabel() != null ? wallet.getLabel() : (wallet.isMasterWallet() ? wallet.getAutomaticName() : wallet.getName());
            Label subTabLabel = new Label(label);
            subTabLabel.setPadding(new Insets(0, 3, 0, 3));
            subTabLabel.setGraphic(getSubTabGlyph(wallet));
            subTabLabel.setContentDisplay(ContentDisplay.TOP);
            subTabLabel.setAlignment(Pos.TOP_CENTER);
            if(isSubTabLabelTruncated(subTabLabel, label)) {
                subTabLabel.setTooltip(new Tooltip(label));
            }
            subTab.setGraphic(subTabLabel);
            subTab.textProperty().bind(subTabLabel.textProperty());
            FXMLLoader walletLoader = new FXMLLoader(getClass().getResource("wallet/wallet.fxml"));
            subTab.setContent(walletLoader.load());
            WalletController controller = walletLoader.getController();

            EventManager.get().post(new WalletOpeningEvent(storage, wallet));

            //Note that only one WalletForm is created per wallet tab, and registered to listen for events. All wallet controllers (except SettingsController) share this instance.
            WalletForm walletForm = new WalletForm(storage, wallet);
            EventManager.get().register(walletForm);
            controller.setWalletForm(walletForm);

            TabData tabData = new WalletTabData(TabData.TabType.WALLET, walletForm);
            subTab.setUserData(tabData);
            if(!wallet.isWhirlpoolChildWallet()) {
                subTab.setContextMenu(getSubTabContextMenu(storage, wallet, subTabs, subTab));
            }

            subTabs.getTabs().add(subTab);
            sortSubTabs(subTabs);
            subTabs.getSelectionModel().select(subTab);

            if(wallet.isValid()) {
                Platform.runLater(() -> walletForm.refreshHistory(AppServices.getCurrentBlockHeight(walletForm.getWallet().getCoin())));
            }

            return walletForm;
        } catch(IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Whether the given wallet is a separately-seeded MWEB (private) wallet that is linked to a public wallet - i.e.
     * its own master wallet carrying ScriptType.MWEB (as opposed to the same-seed MWEB child, which is not a master
     * wallet) with a configured public-wallet association. Such a wallet is nested as an amber sub-tab under its public
     * wallet to signal it derives from a different seed.
     */
    private boolean isLinkedForeignMweb(Wallet wallet, Storage storage) {
        return wallet.getScriptType() == ScriptType.MWEB && wallet.isMasterWallet() && storage != null
                && Config.get().getPublicWalletIdForMwebWalletId(storage.getWalletId(wallet)) != null;
    }

    private boolean isLinkedForeignMweb(WalletTabData walletTabData) {
        return isLinkedForeignMweb(walletTabData.getWallet(), walletTabData.getStorage());
    }

    private void sortSubTabs(TabPane subTabs) {
        subTabs.getTabs().sort((o1, o2) -> {
            //The LitVM sub-tab is an extension of the wallet rather than an account, so it always sorts last
            boolean litVm1 = !isWalletSubTab(o1);
            boolean litVm2 = !isWalletSubTab(o2);
            if(litVm1 || litVm2) {
                return Boolean.compare(litVm1, litVm2);
            }
            WalletTabData tabData1 = (WalletTabData)o1.getUserData();
            WalletTabData tabData2 = (WalletTabData)o2.getUserData();
            //A separately-seeded linked MWEB wallet always sorts last so it reads as an appended linked wallet
            boolean foreign1 = isLinkedForeignMweb(tabData1);
            boolean foreign2 = isLinkedForeignMweb(tabData2);
            if(foreign1 != foreign2) {
                return foreign1 ? 1 : -1;
            }
            return tabData1.getWallet().compareTo(tabData2.getWallet());
        });
    }

    /**
     * The top-level tab whose sub-tabs contain the open wallet with the given id, or null if no such wallet is open.
     */
    private Tab getWalletTabForId(String walletId) {
        if(walletId == null) {
            return null;
        }
        for(Tab tab : tabs.getTabs()) {
            if(tab.getUserData() instanceof WalletTabData) {
                TabPane subTabs = (TabPane)tab.getContent();
                for(Tab subTab : subTabs.getTabs()) {
                    WalletTabData walletTabData = (WalletTabData)subTab.getUserData();
                    if(walletId.equals(walletTabData.getStorage().getWalletId(walletTabData.getWallet()))) {
                        return tab;
                    }
                }
            }
        }
        return null;
    }

    private String getOpenWalletId(Wallet wallet) {
        for(Tab tab : tabs.getTabs()) {
            if(tab.getUserData() instanceof WalletTabData) {
                TabPane subTabs = (TabPane)tab.getContent();
                for(Tab subTab : subTabs.getTabs()) {
                    WalletTabData walletTabData = (WalletTabData)subTab.getUserData();
                    if(walletTabData.getWallet() == wallet) {
                        return walletTabData.getStorage().getWalletId(wallet);
                    }
                }
            }
        }
        return null;
    }

    /**
     * If a separately-seeded MWEB wallet linked to the given (just-opened) public wallet is already open as its own
     * top-level tab, move it under the public wallet's sub-tabs.
     */
    private void nestLinkedMwebWalletIfOpen(Storage publicStorage, Wallet publicWallet, Tab publicWalletTab) {
        if(publicWallet.getScriptType() == ScriptType.MWEB) {
            return;
        }
        Tab mwebWalletTab = getWalletTabForId(Config.get().getLinkedMwebWalletId(publicStorage.getWalletId(publicWallet)));
        if(mwebWalletTab != null && mwebWalletTab != publicWalletTab) {
            moveWalletSubTabs(mwebWalletTab, publicWalletTab);
        }
    }

    /**
     * Moves all sub-tabs from a standalone wallet tab into another wallet's sub-tabs, removing the now-empty source
     * tab. The sub-tabs are detached before the source tab is removed so no WalletTabsClosedEvent fires - the moved
     * WalletForm(s) and storage stay alive. Used to nest a separately-opened linked MWEB wallet under its public wallet.
     */
    private void moveWalletSubTabs(Tab fromTab, Tab toTab) {
        TabPane fromSubTabs = (TabPane)fromTab.getContent();
        TabPane toSubTabs = (TabPane)toTab.getContent();
        List<Tab> movingSubTabs = new ArrayList<>(fromSubTabs.getTabs());
        fromSubTabs.getTabs().clear();
        tabs.getTabs().remove(fromTab);

        subTabsVisible = true;
        Tab lastMoved = null;
        for(Tab subTab : movingSubTabs) {
            if(isLinkedForeignMweb((WalletTabData)subTab.getUserData()) && !subTab.getStyleClass().contains("linked-seed")) {
                subTab.getStyleClass().add("linked-seed");
            }
            toSubTabs.getTabs().add(subTab);
            lastMoved = subTab;
        }
        sortSubTabs(toSubTabs);
        setSubTabsVisible(toSubTabs, true);
        tabs.getSelectionModel().select(toTab);
        if(lastMoved != null) {
            toSubTabs.getSelectionModel().select(lastMoved);
        }
    }

    /**
     * Detaches a sub-tab from a wallet's sub-tabs back into its own top-level tab (mirrors the master branch of
     * addWalletTab, reusing the existing WalletForm). Used when a linked MWEB wallet is unlinked while both are open.
     */
    private void detachSubTabToOwnTab(TabPane fromSubTabs, Tab subTab) {
        WalletTabData walletTabData = (WalletTabData)subTab.getUserData();
        Storage storage = walletTabData.getStorage();
        Wallet wallet = walletTabData.getWallet();
        WalletForm walletForm = walletTabData.getWalletForm();

        fromSubTabs.getTabs().remove(subTab);
        subTab.getStyleClass().remove("linked-seed");

        Tab tab = new Tab("");
        WalletIcon walletIcon = new WalletIcon(storage, wallet);
        walletIcon.setOpacity(TAB_LABEL_GRAPHIC_OPACITY_ACTIVE);
        Label tabLabel = new Label(storage.getWalletName(wallet));
        tabLabel.setGraphic(walletIcon);
        tabLabel.setGraphicTextGap(5.0);
        tab.setGraphic(tabLabel);
        tab.setClosable(true);

        TabPane subTabs = new TabPane();
        subTabs.setSide(Side.LEFT);
        subTabs.rotateGraphicProperty().set(true);
        subTabs.getTabs().add(subTab);
        setSubTabsVisible(subTabs, areSubTabsVisible());
        tab.setContent(subTabs);
        tab.setUserData(new WalletTabData(TabData.TabType.WALLET, walletForm));
        tab.setContextMenu(getTabContextMenu(tab));

        walletForm.lockedProperty().addListener((observable, oldValue, newValue) -> {
            setSubTabsVisible(subTabs, !newValue && areSubTabsVisible());
        });
        subTabs.getSelectionModel().selectedItemProperty().addListener((observable, old_val, selectedTab) -> {
            if(selectedTab != null) {
                EventManager.get().post(new WalletTabSelectedEvent(tab));
            }
        });
        subTabs.getTabs().addListener((ListChangeListener<Tab>) c -> {
            if(c.next() && (c.wasAdded() || c.wasRemoved())) {
                EventManager.get().post(new OpenWalletsEvent(tabs.getScene().getWindow(), getOpenWalletTabData()));
            }
        });

        tabs.getTabs().add(tab);
        tabs.getSelectionModel().select(tab);
    }

    private void reconcileLinkedMwebTab(Wallet eventWallet) {
        String eventWalletId = getOpenWalletId(eventWallet);
        if(eventWalletId == null) {
            return;
        }
        String publicWalletId = eventWallet.getScriptType() == ScriptType.MWEB
                ? Config.get().getPublicWalletIdForMwebWalletId(eventWalletId) : eventWalletId;
        Tab publicWalletTab = getWalletTabForId(publicWalletId);
        if(publicWalletTab == null) {
            return;
        }

        String linkedMwebId = Config.get().getLinkedMwebWalletId(publicWalletId);
        if(linkedMwebId != null) {
            //Newly (or still) linked: nest the MWEB wallet, if open in its own tab, under the public wallet
            Tab mwebWalletTab = getWalletTabForId(linkedMwebId);
            if(mwebWalletTab != null && mwebWalletTab != publicWalletTab) {
                moveWalletSubTabs(mwebWalletTab, publicWalletTab);
            }
        } else {
            //Unlinked: move any nested foreign MWEB sub-tab back out into its own top-level tab
            TabPane publicSubTabs = (TabPane)publicWalletTab.getContent();
            List<Tab> nestedForeign = publicSubTabs.getTabs().stream()
                    .filter(subTab -> ((WalletTabData)subTab.getUserData()).getWallet().getScriptType() == ScriptType.MWEB
                            && ((WalletTabData)subTab.getUserData()).getWallet().isMasterWallet())
                    .collect(Collectors.toList());
            for(Tab subTab : nestedForeign) {
                detachSubTabToOwnTab(publicSubTabs, subTab);
            }
            if(publicSubTabs.getTabs().size() == 1) {
                setSubTabsVisible(publicSubTabs, areSubTabsVisible());
            }
        }
    }

    @Subscribe
    public void walletLinkChanged(WalletLinkChangedEvent event) {
        Platform.runLater(() -> reconcileLinkedMwebTab(event.getWallet()));
    }

    //The LitVM sub-tab carries its wallet's form for menus and focus, but is not a wallet of its own
    private static boolean isWalletSubTab(Tab subTab) {
        return !(subTab.getUserData() instanceof LitVmTabData);
    }

    /**
     * Adds the LitVM sub-tab for a master wallet with a linked LitVM account, MWEB-style: amber when the account is
     * separate from the wallet's seed, like a separately seeded MWEB wallet.
     */
    private void addLitVmSubTab(TabPane subTabs, WalletForm walletForm, boolean select) {
        Tab subTab = new Tab();
        subTab.setClosable(false);
        if(walletForm.getWallet().getLitVmLink().isSeparateAccount()) {
            subTab.getStyleClass().add("linked-seed");
        }
        Label subTabLabel = new Label("LitVM");
        subTabLabel.setPadding(new Insets(0, 3, 0, 3));
        Glyph glyph = new Glyph(FontAwesome5.FONT_NAME, FontAwesome5.Glyph.LINK);
        glyph.setFontSize(12);
        subTabLabel.setGraphic(glyph);
        subTabLabel.setContentDisplay(ContentDisplay.TOP);
        subTabLabel.setAlignment(Pos.TOP_CENTER);
        subTab.setGraphic(subTabLabel);
        subTab.setContent(new LitVmPane(walletForm));
        subTab.setUserData(new LitVmTabData(walletForm));
        //Locking hides the sub-tab bar and shows the lock screen on the wallet's own tab, so move off LitVM
        walletForm.lockedProperty().addListener((observable, oldValue, locked) -> {
            if(locked && subTabs.getSelectionModel().getSelectedItem() == subTab) {
                subTabs.getTabs().stream().filter(AppController::isWalletSubTab).findFirst().ifPresent(walletSubTab -> subTabs.getSelectionModel().select(walletSubTab));
            }
        });

        subTabs.getTabs().add(subTab);
        sortSubTabs(subTabs);
        subTabsVisible = true;
        setSubTabsVisible(subTabs, !walletForm.isLocked());
        if(select) {
            subTabs.getSelectionModel().select(subTab);
        }
    }

    private Tab getMasterWalletTab(Wallet masterWallet) {
        return tabs.getTabs().stream().filter(tab -> tab.getUserData() instanceof WalletTabData walletTabData && walletTabData.getWallet() == masterWallet)
                .findFirst().orElse(null);
    }

    private Tab getLitVmSubTab(TabPane subTabs) {
        return subTabs.getTabs().stream().filter(subTab -> !isWalletSubTab(subTab)).findFirst().orElse(null);
    }

    @Subscribe
    public void walletLitVmChanged(WalletLitVmChangedEvent event) {
        Platform.runLater(() -> {
            Tab walletTab = getMasterWalletTab(event.getWallet());
            if(walletTab == null) {
                return;
            }

            TabPane subTabs = (TabPane)walletTab.getContent();
            Tab existing = getLitVmSubTab(subTabs);
            if(existing != null) {
                subTabs.getTabs().remove(existing);
            }

            WalletTabData walletTabData = (WalletTabData)walletTab.getUserData();
            if(event.getWallet().getLitVmLink() != null) {
                addLitVmSubTab(subTabs, walletTabData.getWalletForm(), existing == null);
            } else if(subTabs.getTabs().size() == 1) {
                setSubTabsVisible(subTabs, areSubTabsVisible());
            }
        });
    }

    private Glyph getSubTabGlyph(Wallet wallet) {
        Glyph tabGlyph;
        StandardAccount standardAccount = wallet.getStandardAccountType();
        if(standardAccount == StandardAccount.WHIRLPOOL_PREMIX) {
            tabGlyph = new Glyph(FontAwesome5.FONT_NAME, FontAwesome5.Glyph.RANDOM);
        } else if(standardAccount == StandardAccount.WHIRLPOOL_POSTMIX) {
            tabGlyph = new Glyph("FontAwesome", FontAwesome.Glyph.SEND);
        } else if(standardAccount == StandardAccount.WHIRLPOOL_BADBANK) {
            tabGlyph = new Glyph(FontAwesome5.FONT_NAME, FontAwesome5.Glyph.BIOHAZARD);
        } else {
            tabGlyph = new Glyph(FontAwesome5.FONT_NAME, FontAwesome5.Glyph.ARROW_DOWN);
        }

        tabGlyph.setFontSize(12);
        return tabGlyph;
    }

    public WalletForm getSelectedWalletForm() {
        Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
        if(selectedTab != null) {
            TabData tabData = (TabData)selectedTab.getUserData();
            if(tabData instanceof WalletTabData) {
                TabPane subTabs = (TabPane)selectedTab.getContent();
                Tab selectedSubTab = subTabs.getSelectionModel().getSelectedItem();
                WalletTabData subWalletTabData = (WalletTabData)selectedSubTab.getUserData();
                return subWalletTabData.getWalletForm();
            }
        }

        return null;
    }

    public List<WalletForm> getSelectedWalletForms() {
        Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
        if(selectedTab != null) {
            TabData tabData = (TabData) selectedTab.getUserData();
            if(tabData instanceof WalletTabData) {
                TabPane subTabs = (TabPane) selectedTab.getContent();
                return subTabs.getTabs().stream().filter(AppController::isWalletSubTab).map(subTab -> ((WalletTabData) subTab.getUserData()).getWalletForm()).collect(Collectors.toList());
            }
        }

        return Collections.emptyList();
    }

    private void addTransactionTab(String name, File file, String string, PSBT contextPsbt) throws ParseException, PSBTParseException, TransactionParseException {
        if(Utils.isBase64(string) && !Utils.isHex(string)) {
            addTransactionTab(name, file, Base64.getDecoder().decode(string), contextPsbt);
        } else if(Utils.isHex(string)) {
            addTransactionTab(name, file, Utils.hexToBytes(string), contextPsbt);
        } else {
            throw new ParseException("Input is not base64 or hex", 0);
        }
    }

    private void addTransactionTab(String name, File file, byte[] bytes, PSBT contextPsbt) throws PSBTParseException, ParseException, TransactionParseException {
        if(PSBT.isPSBT(bytes)) {
            //Don't verify signatures here - provided PSBT may omit UTXO data that can be found when combining with an existing PSBT
            PSBT psbt = new PSBT(bytes, false);
            if(verifyTransactionContext(contextPsbt, null, psbt, "loaded")) {
                addTransactionTab(name, file, psbt);
            }
        } else if(Transaction.isTransaction(bytes)) {
            try {
                Transaction transaction = new Transaction(bytes);
                if(verifyTransactionContext(contextPsbt, transaction, null, "loaded")) {
                    addTransactionTab(name, file, transaction);
                }
            } catch(Exception e) {
                throw new TransactionParseException(e.getMessage());
            }
        } else {
            throw new ParseException("Not a valid PSBT or transaction", 0);
        }
    }

    private void addTransactionTab(String name, File file, Transaction transaction) {
        addTransactionTab(name, file, transaction, null, null, null, null);
    }

    private void addTransactionTab(String name, File file, PSBT psbt) {
        //Add any missing previous outputs if available in open wallets
        for(PSBTInput psbtInput : psbt.getPsbtInputs()) {
            if(psbtInput.getUtxo() == null) {
                for(Wallet wallet : AppServices.get().getOpenWallets().keySet().stream().filter(Wallet::isValid).toList()) {
                    TransactionOutPoint outpoint = psbtInput.getInput().getOutpoint();
                    BlockTransaction blockTransaction = wallet.getWalletTransaction(outpoint.getHash());
                    if(blockTransaction != null && blockTransaction.getTransaction().getOutputs().size() > outpoint.getIndex()) {
                        psbtInput.setNonWitnessUtxo(blockTransaction.getTransaction());
                        ScriptType type = psbtInput.getScriptType();
                        if(type != null && Arrays.asList(ScriptType.WITNESS_TYPES).contains(type)) {
                            psbtInput.setWitnessUtxo(blockTransaction.getTransaction().getOutputs().get((int)outpoint.getIndex()));
                            psbtInput.setNonWitnessUtxo(null);
                        }
                        break;
                    }
                }
            }
        }

        //Add DNS payment information if not already cached
        for(PSBTOutput psbtOutput : psbt.getPsbtOutputs()) {
            if(psbtOutput.getDnssecProof() != null && !psbtOutput.getDnssecProof().isEmpty()) {
                Address address = psbtOutput.getScript() != null ? psbtOutput.getScript().getToAddress() : null;
                if(address != null && DnsPaymentCache.getDnsPayment(address) == null) {
                    try {
                        Optional<DnsPayment> optDnsPayment = psbtOutput.getDnsPayment();
                        if(optDnsPayment.isPresent() && address.equals(optDnsPayment.get().bitcoinURI().getAddress())) {
                            DnsPaymentCache.putDnsPayment(address, optDnsPayment.get());
                        }
                    } catch(Exception e) {
                        log.debug("Error resolving DNS payment", e);
                    }
                }

                SilentPaymentAddress silentPaymentAddress = psbtOutput.getSilentPaymentAddress();
                if(address != null && silentPaymentAddress == null) {
                    silentPaymentAddress = AppServices.get().getOpenWallets().keySet().stream()
                            .map(wallet -> wallet.getSilentPaymentAddress(address)).filter(Objects::nonNull).findFirst().orElse(null);
                }
                if(silentPaymentAddress != null && DnsPaymentCache.getDnsPayment(silentPaymentAddress) == null) {
                    try {
                        Optional<DnsPayment> optDnsPayment = psbtOutput.getDnsPayment();
                        if(optDnsPayment.isPresent() && silentPaymentAddress.equals(optDnsPayment.get().bitcoinURI().getSilentPaymentAddress())) {
                            DnsPaymentCache.putDnsPayment(silentPaymentAddress, optDnsPayment.get());
                        }
                    } catch(Exception e) {
                        log.debug("Error resolving DNS payment", e);
                    }
                }
            }
        }

        Window psbtWalletWindow = AppServices.get().getWindowForPSBT(psbt);
        if(psbtWalletWindow != null && !tabs.getScene().getWindow().equals(psbtWalletWindow)) {
            EventManager.get().post(new ViewPSBTEvent(psbtWalletWindow, name, file, psbt));
            if(psbtWalletWindow instanceof Stage) {
                Stage stage = (Stage)psbtWalletWindow;
                stage.toFront();
            }
        } else {
            addTransactionTab(name, file, psbt.getTransaction(), psbt, null, null, null);
        }
    }

    private void addTransactionTab(Transaction transaction, TransactionView initialView, Integer initialIndex) {
        addTransactionTab(null, null, transaction, null, null, initialView, initialIndex);
    }

    private void addTransactionTab(BlockTransaction blockTransaction, TransactionView initialView, Integer initialIndex) {
        addTransactionTab(blockTransaction.getLabel(), null, blockTransaction.getTransaction(), null, blockTransaction, initialView, initialIndex);
    }

    private void addTransactionTab(String name, File file, Transaction transaction, PSBT psbt, BlockTransaction blockTransaction, TransactionView initialView, Integer initialIndex) {
        for(Tab tab : tabs.getTabs()) {
            TabData tabData = (TabData)tab.getUserData();
            if(tabData instanceof TransactionTabData transactionTabData) {
                if(isExistingTransaction(transactionTabData, transaction, psbt, getTabName(tab))) {
                    handleTransactionMerge(transactionTabData, psbt, name, tab);
                    return;
                }

                if(transactionTabData.getPsbt() != null && transactionTabData.getPsbt().possibleUnverifiableSilentPaymentsTransaction(transaction) && !openUnverifiableTransaction(getTabName(tab))) {
                    return;
                }
            }
        }

        if(psbt != null) {
            try {
                //Any PSBTs that have reached this point could not be combined with an existing PSBT. Verify signatures before continuing
                psbt.verifySignatures();
            } catch(PSBTSignatureException e) {
                AppServices.showErrorDialog("Invalid PSBT", e.getMessage());
                return;
            }

            try {
                AppServices.verifySilentPaymentScripts(null, psbt);
            } catch(InvalidSilentPaymentException e) {
                Optional<ButtonType> result = AppServices.showWarningDialog("Unverified Silent Payment Outputs",
                        "The silent payments outputs of this PSBT cannot be verified, so it cannot be signed, exported or broadcast. These outputs may not pay the addresses they are shown as paying.\n\n" +
                        e.getMessage() + "\n\nOpen the transaction to inspect it?", ButtonType.YES, ButtonType.NO);
                if(result.isEmpty() || result.get() != ButtonType.YES) {
                    return;
                }
            }

            try {
                psbt.verifySigHashes();
            } catch(PSBTSignatureException e) {
                Optional<ButtonType> result = AppServices.showWarningDialog("Non-Default Sighash",
                        e.getMessage() + "\n\nReview this PSBT carefully before signing.\n\nOpen the transaction?", ButtonType.YES, ButtonType.NO);
                if(result.isEmpty() || result.get() != ButtonType.YES) {
                    return;
                }
            }
        }

        //Skip the warning for already-confirmed transactions loaded for inspection
        if(blockTransaction == null) {
            List<TransactionOutput> unknownScriptOutputs = new ArrayList<>();
            for(int i = 0; i < transaction.getOutputs().size(); i++) {
                TransactionOutput txOutput = transaction.getOutputs().get(i);
                if(txOutput.getValue() > 0 && txOutput.getScript().getToAddress() == null) {
                    //Silent payment outputs have an empty script and non-zero value until the recipient script is computed
                    if(psbt != null && i < psbt.getPsbtOutputs().size() && psbt.getPsbtOutputs().get(i).getSilentPaymentAddress() != null) {
                        continue;
                    }
                    unknownScriptOutputs.add(txOutput);
                }
            }
            if(!unknownScriptOutputs.isEmpty() && !confirmUnknownScriptOutputs(unknownScriptOutputs)) {
                return;
            }
        }

        //The tab belongs to the transaction's coin: built under it so addresses render in that chain's format, and
        //selecting it makes that the active coin (a PSBT opened from text used whichever wallet was focused last)
        com.sparrowwallet.drongo.Coin transactionCoin = TransactionCoin.of(psbt == null ? null : psbt.getCoin(),
                new ArrayList<>(AppServices.get().getOpenWallets().keySet()),
                wallet -> transaction.getInputs().stream().anyMatch(wallet::isWalletTxo), Wallet::getCoin,
                com.sparrowwallet.drongo.Coin.getGlobal());
        com.sparrowwallet.drongo.Coin previousCoin = com.sparrowwallet.drongo.Coin.beginScope(transactionCoin);
        try {
            String tabName = name;

            if(tabName == null || tabName.isEmpty()) {
                tabName = "[" + transaction.getTxId().toString().substring(0, 6) + "]";
            }

            Tab tab = new Tab(tabName);
            Glyph glyph = new Glyph("FontAwesome", FontAwesome.Glyph.SEND);
            glyph.setFontSize(10.0);
            //Wrapped so the tabs overflow menu, which can only copy Label and ImageView graphics, does not copy the glyph without its font
            StackPane glyphPane = new StackPane(glyph);
            glyphPane.setOpacity(TAB_LABEL_GRAPHIC_OPACITY_ACTIVE);
            setTransactionTabWidth(tab);
            tab.textProperty().addListener((observable, oldValue, newValue) -> setTransactionTabWidth(tab));
            tab.setGraphic(glyphPane);
            tab.setContextMenu(getTabContextMenu(tab));
            tab.setClosable(true);
            FXMLLoader transactionLoader = new FXMLLoader(getClass().getResource("transaction/transaction.fxml"));
            tab.setContent(transactionLoader.load());
            TransactionController controller = transactionLoader.getController();

            TransactionData transactionData;
            if(psbt != null) {
                transactionData = new TransactionData(name, psbt);
                var tx = transactionData.getTransaction();
                var tx2 = new Transaction();
                tx2.setVersion(tx.getVersion());
                tx2.setLocktime(tx.getLocktime());
                for (var in : tx.getInputs()) {
                    var hash = in.getOutpoint().getHash();
                    WalletNode node = null;
                    for(var wallet : AppServices.get().getOpenWallets().keySet()) {
                        node = wallet.getWalletMwebOutputIds().get(hash);
                        if(node != null) break;
                    }
                    if (node != null) {
                        for (var utxo : node.getUnspentTransactionOutputs()) {
                            if (MwebUtils.getOutputId(node.getWallet(), utxo).equals(hash)) {
                                var op = new TransactionOutPoint(utxo.getHash(), utxo.getIndex());
                                in = new TransactionInput(tx2, op, new byte[0]);
                            }
                        }
                    }
                    tx2.addInput(in);
                }
                tx.getOutputs().forEach(tx2::addOutput);
                transactionData.setTransaction(tx2);
            } else if(blockTransaction != null) {
                transactionData = new TransactionData(name, blockTransaction);
            } else {
                transactionData = new TransactionData(name, transaction);
            }

            //The tab's views handle the app's events as this coin from here on, also while another coin's tab is in front
            transactionData.setCoin(transactionCoin);
            controller.setTransactionData(transactionData);
            if(initialView != null) {
                controller.setInitialView(initialView, initialIndex);
            }
            controller.initializeView();

            TabData tabData = new TransactionTabData(TabData.TabType.TRANSACTION, file, transactionData, transactionCoin);
            tab.setUserData(tabData);

            tabs.getTabs().add(tab);
            tabs.getSelectionModel().select(tab);
            //The view the transaction was opened from is hidden, so focus goes to the new tab rather than falling to the status bar
            Platform.runLater(tabs::requestFocus);
        } catch(IOException e) {
            throw new RuntimeException(e);
        } finally {
            com.sparrowwallet.drongo.Coin.endScope(previousCoin);
        }
    }

    private boolean isExistingTransaction(TransactionTabData transactionTabData, Transaction transaction, PSBT psbt, String tabName) {
        PSBT currentPsbt = transactionTabData.getPsbt();
        Transaction currentTransaction = transactionTabData.getTransaction();

        if(currentPsbt != null && psbt != null && currentPsbt.matches(psbt)) {
            return true;
        } else if(currentTransaction.calculateTxId(false).equals(transaction.calculateTxId(false))) {
            if(currentTransaction.calculateTxId(currentTransaction.isSegwit()).equals(transaction.calculateTxId(transaction.isSegwit()))) {
                return true;
            } else if(currentPsbt == null) {
                AppServices.showWarningDialog("Suspicious Transaction",
                        "This transaction has the same txid as the transaction in tab " + tabName + ", but contains different witnesses. It will be opened in a separate tab.");
            }
        }

        return false;
    }

    private void handleTransactionMerge(TransactionTabData transactionTabData, PSBT psbt, String name, Tab tab) {
        PSBT currentPsbt = transactionTabData.getPsbt();

        if(currentPsbt != null && psbt != null && !currentPsbt.isFinalized()) {
            if(!psbt.isFinalized()) {
                //As per BIP174, combine PSBTs with matching transactions so long as they are not yet finalized
                try {
                    PSBT combinedPsbt = currentPsbt.verifyCombinedSignatures(psbt);
                    //A combine can resolve a silent payment output script, which is only valid if the metadata provided with it proves the claimed address
                    AppServices.verifySilentPaymentScripts(transactionTabData.getTransactionData().getSigningWallet(), combinedPsbt);
                    currentPsbt.combine(psbt);
                    //The combine brings in whatever MWEB parts the other PSBT carried signed
                    transactionTabData.getTransactionData().psbtArrived(psbt);
                    setTabName(tab, name);
                    EventManager.get().post(new PSBTCombinedEvent(currentPsbt));
                } catch(PSBTSignatureException e) {
                    AppServices.showErrorDialog("Invalid PSBT", e.getMessage());
                } catch(InvalidSilentPaymentException e) {
                    AppServices.showErrorDialog("Unverified Silent Payment Outputs", e.getMessage());
                }
            } else {
                //If the new PSBT is finalized, copy the finalized fields to the existing unfinalized PSBT
                try {
                    //The finalized PSBT replaces the existing one, so its signatures are verified first. A finalized MWEB transaction differs from
                    //the unfinalized one it was built from, so it cannot be matched against it and is taken as provided
                    if(psbt.getPsbtKernels().isEmpty()) {
                        currentPsbt.verifyFinalizedSignatures(psbt);
                    }
                    transactionTabData.setPsbt(psbt);
                    transactionTabData.getTransactionData().psbtArrived(psbt);
                    setTabName(tab, name);
                    EventManager.get().post(new PSBTFinalizedEvent(psbt));
                } catch(PSBTSignatureException e) {
                    AppServices.showErrorDialog("Invalid PSBT", e.getMessage());
                }
            }
        }

        tabs.getSelectionModel().select(tab);
    }

    private boolean verifyPSBT(Wallet signingWallet, PSBT psbt) {
        try {
            AppServices.verifySilentPaymentScripts(signingWallet, psbt);
        } catch(InvalidSilentPaymentException e) {
            showErrorDialog("Unverified Silent Payment Outputs", e.getMessage());
            return false;
        }

        return true;
    }

    private boolean verifyTransactionContext(PSBT contextPsbt, Transaction transaction, PSBT psbt, String source) {
        if(contextPsbt == null || matchesOpenTransactionTab(transaction, psbt)) {
            return true;
        }

        if(psbt == null && contextPsbt.possibleUnverifiableSilentPaymentsTransaction(transaction)) {
            AppServices.showErrorDialog("Silent Payments Transaction", "This transaction pays a silent payment address.\n\nThe signing device must return the PSBT rather than the final transaction, so the silent payment outputs can be verified.");
        } else {
            AppServices.showErrorDialog("Mismatched Transaction", "The " + source + " transaction does not match the transaction in this or any other open tab.\n\nCheck that the correct transaction was signed and exported from the signing device.");
        }

        return false;
    }

    private boolean matchesOpenTransactionTab(Transaction transaction, PSBT psbt) {
        for(Tab tab : tabs.getTabs()) {
            TabData tabData = (TabData)tab.getUserData();
            if(tabData instanceof TransactionTabData transactionTabData) {
                if(transactionTabData.getPsbt() != null) {
                    if(psbt != null ? transactionTabData.getPsbt().matches(psbt) : transactionTabData.getPsbt().matches(transaction)) {
                        return true;
                    }
                } else if(transactionTabData.getTransaction().calculateTxId(false).equals(psbt != null ? psbt.getTransaction().getTxId() : transaction.getTxId())) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean openUnverifiableTransaction(String tabName) {
        Optional<ButtonType> result = AppServices.showWarningDialog(
                "Unverifiable Silent Payments Transaction",
                "This transaction contains an unverifiable silent payments output.\n\n" +
                        "The tab " + tabName + " contains a similar transaction spending to a silent payments address, " +
                        "but this transaction does not contain enough information to determine if the recipient address is correct.\n\n" +
                        "Open the transaction in another tab?", ButtonType.YES, ButtonType.NO);
        return result.isPresent() && result.get() == ButtonType.YES;
    }

    private boolean confirmUnknownScriptOutputs(List<TransactionOutput> unknownScriptOutputs) {
        long totalAmount = unknownScriptOutputs.stream().mapToLong(TransactionOutput::getValue).sum();
        UnitFormat format = Config.get().getUnitFormat() == null ? UnitFormat.DOT : Config.get().getUnitFormat();
        BitcoinUnit unit = Config.get().getBitcoinUnit();
        if(unit == null || unit.equals(BitcoinUnit.AUTO)) {
            unit = totalAmount >= BitcoinUnit.getAutoThreshold() ? BitcoinUnit.BTC : BitcoinUnit.SATOSHIS;
        }
        String amount = unit.equals(BitcoinUnit.BTC) ? format.formatBtcValue(totalAmount) + " " + BitcoinUnit.BTC.getLabel() : format.formatSatsValue(totalAmount) + " " + BitcoinUnit.SATOSHIS.getLabel();
        String outputDesc = unknownScriptOutputs.size() == 1 ? "an output" : unknownScriptOutputs.size() + " outputs";
        Optional<ButtonType> result = AppServices.showWarningDialog("Unknown Script Type",
                "This transaction contains " + outputDesc + " of a non-standard or unrecognised script type, totalling " + amount + ".\n\n" +
                        SparrowWallet.APP_NAME + " cannot resolve these outputs to addresses, so they will not appear in the transaction diagram. " +
                        "Review the individual output(s) in the transaction tree carefully before signing or broadcasting.\n\n" +
                        "Open the transaction?", ButtonType.YES, ButtonType.NO);
        return result.isPresent() && result.get() == ButtonType.YES;
    }

    private String getTabName(Tab tab) {
        return tab.getText();
    }

    private void setTabName(Tab tab, String name){
        if(name != null && !name.isEmpty()) {
            tab.setText(name);
        }
    }

    //The tab header sizes its label to the label's preferred width, so a long name is capped through the preferred width
    private void setTransactionTabWidth(Tab tab) {
        boolean longName = TextUtils.computeTextWidth(Font.getDefault(), tab.getText(), 0.0D) > TAB_LABEL_MAX_WIDTH;
        tab.getStyleClass().remove(LONG_TRANSACTION_TAB_CLASS);
        if(longName) {
            tab.getStyleClass().add(LONG_TRANSACTION_TAB_CLASS);
        }
        tab.setTooltip(longName ? new Tooltip(tab.getText()) : null);
    }

    private ContextMenu getTabContextMenu(Tab tab) {
        ContextMenu contextMenu = new ContextMenu();

        if(tab.getUserData() instanceof WalletTabData walletTabData) {
            MenuItem lock = new MenuItem("Lock");
            Glyph lockGlyph = new Glyph("FontAwesome", FontAwesome.Glyph.LOCK);
            lockGlyph.setFontSize(12);
            lock.setGraphic(lockGlyph);
            lock.disableProperty().bind(walletTabData.getWalletForm().lockedProperty());
            lock.setOnAction(event -> {
                EventManager.get().post(new WalletLockEvent(walletTabData.getWallet()));
            });
            contextMenu.getItems().addAll(lock);

            //Escape hatch for wallets whose coin cannot be inferred (flavor-era wallets copied out of
            //their home dir, and the deliberate Dogecoin/Dingocoin identity collision)
            MenuItem setCoin = new MenuItem("Set Wallet Coin...");
            setCoin.setOnAction(event -> {
                Wallet masterWallet = walletTabData.getWalletForm().getMasterWallet();
                List<com.sparrowwallet.drongo.Coin> coinChoices = com.sparrowwallet.drongo.Coin.availableOn(Network.get());
                ChoiceDialog<com.sparrowwallet.drongo.Coin> coinDialog = new ChoiceDialog<>(coinChoices.contains(masterWallet.getCoin()) ? masterWallet.getCoin() : coinChoices.getFirst(), coinChoices);
                coinDialog.setTitle("Set Wallet Coin");
                coinDialog.setHeaderText("Set the coin for " + masterWallet.getName());
                coinDialog.setContentText("Coin:");
                coinDialog.initOwner(tabs.getScene().getWindow());
                Optional<com.sparrowwallet.drongo.Coin> optCoin = coinDialog.showAndWait();
                if(optCoin.isPresent() && optCoin.get() != masterWallet.getCoin()) {
                    masterWallet.setCoin(optCoin.get());
                    try {
                        walletTabData.getWalletForm().getStorage().saveWallet(masterWallet);
                        AppServices.showWarningDialog("Reopen wallet to apply", "The wallet coin has been set to " + optCoin.get().toDisplayString() + " and saved.\n\nClose and reopen the wallet to apply the change.");
                    } catch(Exception e) {
                        log.error("Error saving wallet coin", e);
                        showErrorDialog("Error Saving Wallet", e.getMessage());
                    }
                }
            });
            contextMenu.getItems().addAll(setCoin);
        }

        MenuItem moveRight = new MenuItem("Move Right");
        moveRight.setAccelerator(new KeyCodeCombination(KeyCode.RIGHT, KeyCombination.CONTROL_DOWN, KeyCombination.SHIFT_DOWN));
        moveRight.setOnAction(event -> {
            int currentIndex = tabs.getSelectionModel().getSelectedIndex();
            if(currentIndex + 1 >= tabs.getTabs().size()) {
                return;
            }
            Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
            tabs.getTabs().removeListener(tabsChangeListener);
            tabs.getTabs().remove(selectedTab);
            tabs.getTabs().add(currentIndex + 1, selectedTab);
            tabs.getTabs().addListener(tabsChangeListener);
            tabs.getSelectionModel().select(selectedTab);
            EventManager.get().post(new RequestOpenWalletsEvent());   //Rearrange recent files list
        });
        MenuItem moveLeft = new MenuItem("Move Left");
        moveLeft.setAccelerator(new KeyCodeCombination(KeyCode.LEFT, KeyCombination.CONTROL_DOWN, KeyCombination.SHIFT_DOWN));
        moveLeft.setOnAction(event -> {
            int currentIndex = tabs.getSelectionModel().getSelectedIndex();
            if(currentIndex == 0) {
                return;
            }
            Tab selectedTab = tabs.getSelectionModel().getSelectedItem();
            tabs.getTabs().removeListener(tabsChangeListener);
            tabs.getTabs().remove(selectedTab);
            tabs.getTabs().add(currentIndex - 1, selectedTab);
            tabs.getTabs().addListener(tabsChangeListener);
            tabs.getSelectionModel().select(selectedTab);
            EventManager.get().post(new RequestOpenWalletsEvent());   //Rearrange recent files list
        });
        contextMenu.getItems().addAll(moveRight, moveLeft);

        contextMenu.setOnShowing(event -> {
            moveRight.setDisable(tabs.getTabs().indexOf(tab) == tabs.getTabs().size() - 1);
            moveLeft.setDisable(tabs.getTabs().indexOf(tab) == 0);
        });

        MenuItem close = new MenuItem("Close");
        close.setOnAction(event -> {
            tabs.getTabs().remove(tab);
        });

        MenuItem closeOthers = new MenuItem("Close Others");
        closeOthers.setOnAction(event -> {
            List<Tab> otherTabs = new ArrayList<>(tabs.getTabs());
            otherTabs.remove(tab);
            tabs.getTabs().removeAll(otherTabs);
        });

        MenuItem closeAll = new MenuItem("Close All");
        closeAll.setOnAction(event -> {
            tabs.getTabs().removeAll(tabs.getTabs());
        });

        contextMenu.getItems().addAll(new SeparatorMenuItem(), close, closeOthers, closeAll);

        if(tab.getUserData() instanceof WalletTabData walletTabData) {
            Menu walletIcon = new Menu("Wallet Icon");
            MenuItem custom = new MenuItem("Custom...");
            custom.setOnAction(event -> {
                setCustomIcon(walletTabData.getWallet());
            });
            MenuItem reset = new MenuItem("Reset");
            reset.setOnAction(event -> {
                resetIcon(walletTabData.getWalletForm());
            });
            walletIcon.getItems().addAll(custom, reset);

            MenuItem delete = new MenuItem("Delete...");
            delete.setOnAction(event -> {
                deleteWallet(walletTabData.getWalletForm());
            });
            contextMenu.getItems().addAll(new SeparatorMenuItem(), walletIcon, delete);
        }

        return contextMenu;
    }

    private void setCustomIcon(Wallet wallet) {
        Stage window = new Stage();

        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Open Image");
        fileChooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("All Files", OsType.getCurrent().equals(OsType.UNIX) ? "*" : "*.*"),
                new FileChooser.ExtensionFilter("Images", "*.png", "*.jpg", "*.jpeg", "*.gif")
        );

        AppServices.moveToActiveWindowScreen(window, 800, 450);
        File file = fileChooser.showOpenDialog(window);
        if(file != null) {
            try {
                byte[] iconData = ImageUtils.resize(file, WalletIcon.SAVE_WIDTH, WalletIcon.SAVE_HEIGHT);
                WalletConfig walletConfig = wallet.getMasterWalletConfig();
                walletConfig.setIconData(iconData, true);
                EventManager.get().post(new WalletConfigChangedEvent(wallet));
            } catch(Exception e) {
                log.error("Error creating custom wallet icon", e);
                showErrorDialog("Error creating custom wallet icon", e.getMessage());
            }
        }
    }

    private void resetIcon(WalletForm walletForm) {
        Wallet masterWallet = walletForm.getMasterWallet();
        if(masterWallet.getWalletConfig() != null && masterWallet.getWalletConfig().isUserIcon()) {
            masterWallet.getWalletConfig().setIconData(null, false);
            EventManager.get().post(new WalletConfigChangedEvent(masterWallet));
        }
    }

    private void renameWallet(WalletForm selectedWalletForm) {
        WalletNameDialog walletNameDialog = new WalletNameDialog(selectedWalletForm.getMasterWallet().getName(), false, null, true);
        walletNameDialog.initOwner(rootStack.getScene().getWindow());
        Optional<WalletNameDialog.NameAndBirthDate> optName = walletNameDialog.showAndWait();
        if(optName.isPresent()) {
            File walletFile = Storage.getWalletFile(optName.get().getName() + "." + PersistenceType.DB.getExtension());
            if(walletFile.exists()) {
                showErrorDialog("Error renaming wallet", "Wallet file " + walletFile.getAbsolutePath() + " already exists.");
                return;
            }

            Storage.CopyWalletService copyWalletService = new Storage.CopyWalletService(selectedWalletForm.getWallet(), walletFile);
            copyWalletService.setOnSucceeded(event -> {
                renamedWallets.put(walletFile, selectedWalletForm.getStorage().getWalletFile());
                tabs.getTabs().remove(tabs.getSelectionModel().getSelectedItem());
                openWalletFile(walletFile, true);
            });
            copyWalletService.setOnFailed(event -> {
                log.error("Error renaming wallet", event.getSource().getException());
                showErrorDialog("Error renaming wallet", event.getSource().getException().getMessage());
            });
            copyWalletService.start();
        }
    }

    private void deleteWallet(WalletForm selectedWalletForm) {
        boolean deletesBackups = selectedWalletForm.getStorage().isInWalletsDir() || selectedWalletForm.getStorage().hasBackups();
        Optional<ButtonType> optButtonType = AppServices.showWarningDialog("Delete " + selectedWalletForm.getWallet().getMasterName() + "?",
                "The wallet file" + (deletesBackups ? " and any backups" : "") + " will be deleted. Are you sure?", ButtonType.NO, ButtonType.YES);
        if(optButtonType.isPresent() && optButtonType.get() == ButtonType.YES) {
            Storage storage = selectedWalletForm.getStorage();
            if(storage.needsPassword(selectedWalletForm.getMasterWallet())) {
                WalletPasswordDialog dlg = new WalletPasswordDialog(selectedWalletForm.getWallet().getMasterName(), WalletPasswordDialog.PasswordRequirement.LOAD);
                dlg.initOwner(rootStack.getScene().getWindow());
                Optional<SecureString> password = dlg.showAndWait();
                if(password.isPresent()) {
                    keyDerivationService = new Storage.KeyDerivationService(storage, password.get(), true);
                    keyDerivationService.setOnSucceeded(workerStateEvent -> {
                        EventManager.get().post(new StorageEvent(selectedWalletForm.getWalletId(), TimedEvent.Action.END, "Done"));

                        try {
                            removeWalletTab(storage);
                            deleteStorage(storage, true);
                        } finally {
                            keyDerivationService = null;
                        }
                    });
                    keyDerivationService.setOnFailed(workerStateEvent -> {
                        EventManager.get().post(new StorageEvent(selectedWalletForm.getWalletId(), TimedEvent.Action.END, "Failed"));
                        if(keyDerivationService.getException() instanceof InvalidPasswordException) {
                            Optional<ButtonType> optResponse = showErrorDialog("Invalid Password", "The wallet password was invalid. Try again?", ButtonType.CANCEL, ButtonType.OK);
                            if(optResponse.isPresent() && optResponse.get().equals(ButtonType.OK)) {
                                Platform.runLater(() -> deleteWallet(selectedWalletForm));
                            }
                        } else {
                            log.error("Error deriving wallet key", keyDerivationService.getException());
                        }
                        keyDerivationService = null;
                    });
                    EventManager.get().post(new StorageEvent(selectedWalletForm.getWalletId(), TimedEvent.Action.START, "Decrypting wallet..."));
                    keyDerivationService.start();
                }
            } else {
                removeWalletTab(storage);
                deleteStorage(storage, true);
            }
        }
    }

    /** Removes the tab of the wallet file being deleted, which is not necessarily the selected one (tab menu Delete). */
    private void removeWalletTab(Storage storage) {
        tabs.getTabs().stream().filter(tab -> tab.getUserData() instanceof WalletTabData walletTabData && walletTabData.getStorage() == storage)
                .findFirst().ifPresent(tab -> tabs.getTabs().remove(tab));
    }

    private void deleteStorage(Storage storage, boolean deleteBackups) {
        if(storage.isClosed()) {
            Platform.runLater(() -> {
                Storage.DeleteWalletService deleteWalletService = new Storage.DeleteWalletService(storage, deleteBackups);
                deleteWalletService.setDelay(Duration.seconds(3));
                deleteWalletService.setPeriod(Duration.hours(1));
                deleteWalletService.setOnSucceeded(event -> {
                    deleteWalletService.cancel();
                    if(!deleteWalletService.getValue()) {
                        showErrorDialog("Error deleting wallet", "Could not delete " + storage.getWalletFile().getName()  + ". Please delete this file manually.");
                    }
                });
                deleteWalletService.setOnFailed(event -> {
                    deleteWalletService.cancel();
                    showErrorDialog("Error deleting wallet", "Could not delete " + storage.getWalletFile().getName()  + ". Please delete this file manually.");
                });
                deleteWalletService.start();
            });
        } else {
            Platform.runLater(() -> deleteStorage(storage, deleteBackups));
        }
    }

    private ContextMenu getSubTabContextMenu(Storage storage, Wallet wallet, TabPane subTabs, Tab subTab) {
        String walletId = storage.getWalletId(wallet);

        ContextMenu contextMenu = new ContextMenu();
        MenuItem rename = new MenuItem("Rename Account");
        rename.setOnAction(event -> {
            Label subTabLabel = (Label)subTab.getGraphic();
            WalletLabelDialog walletLabelDialog = new WalletLabelDialog(subTabLabel.getText());
            walletLabelDialog.initOwner(rootStack.getScene().getWindow());
            Optional<String> optLabel = walletLabelDialog.showAndWait();
            if(optLabel.isPresent()) {
                String label = optLabel.get();
                subTabLabel.setText(label);
                if(isSubTabLabelTruncated(subTabLabel, label)) {
                    subTabLabel.setTooltip(new Tooltip(label));
                } else {
                    subTabLabel.setTooltip(null);
                }

                Wallet renamedWallet = AppServices.get().getWallet(walletId);
                renamedWallet.setLabel(label);
                EventManager.get().post(new WalletLabelChangedEvent(renamedWallet));
            }
        });
        contextMenu.getItems().add(rename);

        if(!wallet.isMasterWallet() && !wallet.isWhirlpoolChildWallet()) {
            MenuItem delete = new MenuItem("Delete Account");
            delete.setOnAction(event -> {
                Optional<ButtonType> optButtonType = AppServices.showWarningDialog("Delete Wallet Account?", "Labels applied in this wallet account will be lost. Are you sure?", ButtonType.CANCEL, ButtonType.OK);
                if(optButtonType.isPresent() && optButtonType.get() == ButtonType.OK) {
                    Wallet deletedWallet = AppServices.get().getWallet(walletId);
                    EventManager.get().post(new WalletDeletedEvent(deletedWallet));
                    subTabs.getTabs().remove(subTab);
                    if(subTabs.getTabs().size() == 1) {
                        setSubTabsVisible(subTabs, areSubTabsVisible());
                    }
                }
            });
            contextMenu.getItems().add(delete);
        }

        contextMenu.setOnShowing(event -> {
            Wallet renameWallet = AppServices.get().getWallet(walletId);
            rename.setDisable(!renameWallet.isValid());
        });

        return contextMenu;
    }

    private boolean isSubTabLabelTruncated(Label subTabLabel, String label) {
        return TextUtils.computeTextWidth(subTabLabel.getFont(), label, 0.0D) > (90-6);
    }

    private void configureSwitchServer() {
        switchServer.getItems().clear();

        Config config = Config.get();
        if(config.getServerType() == ServerType.BITCOIN_CORE && config.getRecentCoreServers() != null && config.getRecentCoreServers().size() > 1) {
            for(Server server : config.getRecentCoreServers()) {
                switchServer.getItems().add(getSwitchServerMenuItem(ServerType.BITCOIN_CORE, server));
            }
        } else if(config.getServerType() == ServerType.ELECTRUM_SERVER && config.getRecentElectrumServers() != null && config.getRecentElectrumServers().size() > 1) {
            for(Server server : config.getRecentElectrumServers()) {
                switchServer.getItems().add(getSwitchServerMenuItem(ServerType.ELECTRUM_SERVER, server));
            }
        }

        switchServer.setVisible(!switchServer.getItems().isEmpty());
    }

    private CheckMenuItem getSwitchServerMenuItem(ServerType serverType, Server server) {
        CheckMenuItem checkMenuItem = new CheckMenuItem(server.getDisplayName());
        boolean selected = (serverType == ServerType.BITCOIN_CORE ? server.equals(Config.get().getCoreServer()) : server.equals(Config.get().getElectrumServer()));
        checkMenuItem.setSelected(selected);
        checkMenuItem.setOnAction(event -> {
            if(!selected) {
                boolean online = onlineProperty().get();
                onlineProperty().set(false);
                if(serverType == ServerType.BITCOIN_CORE) {
                    Config.get().setCoreServer(server);
                } else if(serverType == ServerType.ELECTRUM_SERVER) {
                    Config.get().setElectrumServer(server);
                }
                Platform.runLater(() -> {
                    onlineProperty().set(online);
                    configureSwitchServer();
                });
            } else {
                checkMenuItem.setSelected(true);
            }
        });

        return checkMenuItem;
    }

    public void setServerType(ServerType serverType) {
        if(serverType == ServerType.PUBLIC_ELECTRUM_SERVER && !serverToggle.getStyleClass().contains("public-server")) {
            serverToggle.getStyleClass().add("public-server");
        } else {
            serverToggle.getStyleClass().remove("public-server");
        }

        if(serverType == ServerType.BITCOIN_CORE && !serverToggle.getStyleClass().contains("core-server")) {
            serverToggle.getStyleClass().add("core-server");
        } else {
            serverToggle.getStyleClass().remove("core-server");
        }

        serverToggle.setDisable(!Config.get().hasServer());
    }

    public void setTheme(ActionEvent event) {
        Theme selectedTheme = (Theme)theme.getSelectedToggle().getUserData();
        if(Config.get().getTheme() != selectedTheme) {
            Config.get().setTheme(selectedTheme);
        }

        EventManager.get().post(new ThemeChangedEvent(AppServices.getActiveTheme()));
    }

    private void serverToggleStartAnimation() {
        serverToggleStopAnimation();
        Node thumbArea = serverToggle.lookup(".thumb-area");
        if(thumbArea != null) {
            Timeline timeline = AnimationUtil.getPulse(thumbArea, Duration.millis(600), 1.0, 0.25, 8);
            timeline.play();
            serverToggle.setUserData(new AnimationUtil.AnimatedNode(thumbArea, timeline));
        }
    }

    private void serverToggleStopAnimation() {
        if(serverToggle.getUserData() != null) {
            AnimationUtil.AnimatedNode animatedNode = (AnimationUtil.AnimatedNode)serverToggle.getUserData();
            animatedNode.timeline().stop();
            animatedNode.node().setOpacity(1.0);
            serverToggle.setUserData(null);
        }
    }

    private void tabLabelStartAnimation(Wallet wallet) {
        tabs.getTabs().stream().filter(tab -> tab.getUserData() instanceof WalletTabData && ((TabPane)tab.getContent()).getTabs().stream().map(subTab -> ((WalletTabData)subTab.getUserData()).getWallet()).anyMatch(tabWallet -> tabWallet == wallet)).forEach(this::tabLabelStartAnimation);
    }

    private void tabLabelStartAnimation(Transaction transaction) {
        tabs.getTabs().stream().filter(tab -> tab.getUserData() instanceof TransactionTabData && ((TransactionTabData)tab.getUserData()).getTransaction().getTxId().equals(transaction.getTxId())).forEach(this::tabLabelStartAnimation);
    }

    private void tabLabelStartAnimation(Tab tab) {
        Node graphic = tab.getGraphic();
        if(graphic.getUserData() == null) {
            Timeline timeline = AnimationUtil.getPulse(graphic, Duration.millis(1000), graphic.getOpacity(), 0.1, 8);
            timeline.play();
            graphic.setUserData(timeline);
        }
    }

    private void tabLabelAddFailure(Tab tab) {
        WalletIcon walletIcon = (WalletIcon)tab.getGraphic();
        if(walletIcon.addFailure()) {
            tab.setTooltip(new Tooltip("Error loading transaction history from server"));
        }
    }

    private void tabLabelStopAnimation(Wallet wallet) {
        Set<Wallet> relatedWallets = new HashSet<>(wallet.isMasterWallet() ? wallet.getChildWallets() : wallet.getMasterWallet().getChildWallets());
        relatedWallets.remove(wallet);
        if(!wallet.isMasterWallet()) {
            relatedWallets.add(wallet.getMasterWallet());
        }

        if(loadingWallets.stream().noneMatch(relatedWallets::contains)) {
            tabs.getTabs().stream().filter(tab -> tab.getUserData() instanceof WalletTabData && ((TabPane)tab.getContent()).getTabs().stream().map(subTab -> ((WalletTabData)subTab.getUserData()).getWallet()).anyMatch(tabWallet -> tabWallet == wallet)).forEach(this::tabLabelStopAnimation);
        }
    }

    private void tabLabelStopAnimation(Transaction transaction) {
        tabs.getTabs().stream().filter(tab -> tab.getUserData() instanceof TransactionTabData && ((TransactionTabData)tab.getUserData()).getTransaction().getTxId().equals(transaction.getTxId())).forEach(this::tabLabelStopAnimation);
    }

    private void tabLabelStopAnimation(Tab tab) {
        Node graphic = tab.getGraphic();
        if(graphic.getUserData() != null) {
            Animation animation = (Animation)graphic.getUserData();
            animation.stop();
            graphic.setUserData(null);
            graphic.setOpacity(tab.isSelected() ? TAB_LABEL_GRAPHIC_OPACITY_ACTIVE : TAB_LABEL_GRAPHIC_OPACITY_INACTIVE);
        }
    }

    private void tabLabelRemoveFailure(Tab tab) {
        WalletIcon walletIcon = (WalletIcon)tab.getGraphic();
        walletIcon.removeFailure();
        tab.setTooltip(null);
    }

    private void setTorIcon() {
        TorStatusLabel torStatusLabel = null;
        for(Node node : statusBar.getRightItems()) {
            if(node instanceof TorStatusLabel) {
                torStatusLabel = (TorStatusLabel)node;
            }
        }

        if(!AppServices.isUsingProxy()) {
            if(torStatusLabel != null) {
                torStatusLabel.update();
                statusBar.getRightItems().removeAll(torStatusLabel);
            }
        } else {
            if(torStatusLabel == null) {
                torStatusLabel = new TorStatusLabel();
                statusBar.getRightItems().add(Math.max(statusBar.getRightItems().size() - 2, 0), torStatusLabel);
            } else {
                torStatusLabel.update();
            }
        }
    }

    @Subscribe
    public void themeChanged(ThemeChangedEvent event) {
        //Owned dialogs follow the main window stylesheets, but these non-modal dialogs have no owner
        List<Scene> scenes = new ArrayList<>(List.of(tabs.getScene()));
        if(sendToManyDialog != null) {
            scenes.add(sendToManyDialog.getDialogPane().getScene());
        }
        if(searchWalletDialog != null) {
            scenes.add(searchWalletDialog.getDialogPane().getScene());
        }

        String darkCss = getClass().getResource("darktheme.css").toExternalForm();
        for(Scene scene : scenes) {
            if(event.getTheme() == Theme.DARK) {
                if(!scene.getStylesheets().contains(darkCss)) {
                    scene.getStylesheets().add(darkCss);
                }
            } else {
                scene.getStylesheets().remove(darkCss);
            }
        }

        for(Tab tab : tabs.getTabs()) {
            if(tab.getUserData() instanceof WalletTabData) {
                WalletIcon walletIcon = (WalletIcon)tab.getGraphic();
                walletIcon.refresh();
            }
        }
    }

    @Subscribe
    public void serverTypeChanged(ServerTypeChangedEvent event) {
        setServerType(event.getServerType());
    }

    @Subscribe
    public void activeCoinChanged(ActiveCoinChangedEvent event) {
        //Server config resolves per coin - refresh the toggle to the newly focused coin's settings
        configureSwitchServer();
        setServerType(Config.get().getServerType());
        serverToggle.setDisable(!Config.get().hasServer());
        //A coin that keeps its own connection is not reconnected on coming to the front, so no connection event follows to replace the
        //height of the coin that was in front: the label and the tooltip are set to this coin's own connection and tip here
        connectionLabelHeight = null;
        setServerToggleTooltip(AppServices.getCurrentBlockHeight(event.getCoin()));
    }

    @Subscribe
    public void tabSelected(TabSelectedEvent event) {
        if(tabs.getTabs().contains(event.getTab())) {
            //Only the tab in front names the window, sets the menus and makes its coin the active one. A wallet tab also announces itself when
            //one of its sub tabs is selected, which can happen while it is behind another tab: acted on, that made a background wallet's coin
            //the active coin of the whole window. Logged with its stack, since nothing is known to select a sub tab of a tab that is behind
            if(event.getTab() != tabs.getSelectionModel().getSelectedItem()) {
                log.warn("Tab " + event.getTabName() + " announced a selection while it is not the tab in front. Ignored. Recent changes of the coin in front: "
                        + coinChanges, new Exception("Call stack"));
                return;
            }

            String tabName = event.getTabName();
            if(tabs.getScene() != null) {
                Stage tabStage = (Stage)tabs.getScene().getWindow();
                //The app's own name: Sparrow-Scrypt for the multi-coin app, Sparrow-<ticker> for a single-coin flavor
                tabStage.setTitle(SparrowWallet.APP_NAME + " - " + tabName);
            }

            if(event instanceof TransactionTabSelectedEvent) {
                TransactionTabSelectedEvent txTabEvent = (TransactionTabSelectedEvent)event;
                TransactionTabData transactionTabData = txTabEvent.getTransactionTabData();
                //Like a wallet tab, a transaction tab makes its own coin the active one
                com.sparrowwallet.drongo.Coin transactionCoin = transactionTabData.getCoin();
                if(transactionCoin != null && transactionCoin != com.sparrowwallet.drongo.Coin.getGlobal()) {
                    noteCoinChange(transactionCoin, tabName);
                    com.sparrowwallet.drongo.Coin.set(transactionCoin);
                    EventManager.get().post(new ActiveCoinChangedEvent(transactionCoin));
                }
                Transaction transaction = transactionTabData.getTransaction();
                if(transactionTabData.getPsbt() == null || transaction.hasScriptSigs() || transaction.hasWitnesses()) {
                    saveTransaction.setVisible(true);
                    saveTransaction.setDisable(false);
                } else {
                    saveTransaction.setVisible(false);
                }
                lockWallet.setDisable(true);
                exportWallet.setDisable(true);
                showLoadingLog.setDisable(true);
                showTxHex.setDisable(false);
                showPayNym.setDisable(true);
            } else if(event instanceof WalletTabSelectedEvent) {
                WalletTabSelectedEvent walletTabEvent = (WalletTabSelectedEvent)event;
                WalletTabData walletTabData = walletTabEvent.getWalletTabData();
                if(walletTabData.getWallet() != null) {
                    //Focusing a wallet tab makes its coin the active coin so the foreground UI reflects that
                    //wallet's chain (one app, one tab per coin). Backward compatible: single-coin flavor
                    //wallets resolve getCoin() to the process coin, so this is a no-op there. Background sync
                    //must set each wallet's own coin separately - the focused-tab coin only drives the foreground.
                    //Compare against the global coin, not Coin.get() - this can fire inside addWalletTab's scope.
                    com.sparrowwallet.drongo.Coin walletCoin = walletTabData.getWallet().getCoin();
                    if(walletCoin != com.sparrowwallet.drongo.Coin.getGlobal()) {
                        noteCoinChange(walletCoin, tabName);
                        com.sparrowwallet.drongo.Coin.set(walletCoin);
                        EventManager.get().post(new ActiveCoinChangedEvent(walletCoin));
                    }
                }
                saveTransaction.setVisible(true);
                saveTransaction.setDisable(true);
                lockWallet.setDisable(walletTabData.getWalletForm().lockedProperty().get());
                exportWallet.setDisable(walletTabData.getWallet() == null || !walletTabData.getWallet().isValid() || walletTabData.getWalletForm().isLocked());
                refreshWallet.setText(walletTabData.getWallet() == null || walletTabData.getWalletForm().getMasterWallet().getChildWallets().stream().allMatch(Wallet::isNested) ? "Refresh Wallet" : "Refresh Wallet Account");
                showLoadingLog.setDisable(false);
                showTxHex.setDisable(true);
                showPayNym.setDisable(exportWallet.isDisable() || !walletTabData.getWallet().hasPaymentCode());
            }
        }
    }

    @Subscribe
    public void transactionExtractedEvent(TransactionExtractedEvent event) {
        for(Tab tab : tabs.getTabs()) {
            TabData tabData = (TabData) tab.getUserData();
            if(tabData instanceof TransactionTabData) {
                TransactionTabData transactionTabData = (TransactionTabData)tabData;
                if(transactionTabData.getTransaction() == event.getFinalTransaction()) {
                    saveTransaction.setVisible(true);
                    saveTransaction.setDisable(false);
                }
            }
        }
    }

    @Subscribe
    public void walletAddressesChanged(WalletAddressesChangedEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null) {
            if(selectedWalletForm.getWalletId().equals(event.getWalletId())) {
                exportWallet.setDisable(!event.getWallet().isValid() || selectedWalletForm.isLocked());
                showPayNym.setDisable(exportWallet.isDisable() || !event.getWallet().hasPaymentCode());
            }
        }

        for(Tab walletTab : tabs.getTabs()) {
            TabData tabData = (TabData) walletTab.getUserData();
            if(tabData instanceof WalletTabData walletTabData) {
                if(walletTabData.getWalletForm().getWalletId().equals(event.getWalletId()) && event.getWallet().isMasterWallet()) {
                    TabPane subTabs = (TabPane)walletTab.getContent();
                    Tab masterTab = subTabs.getTabs().stream().filter(tab -> isWalletSubTab(tab) && ((WalletTabData)tab.getUserData()).getWallet().isMasterWallet()).findFirst().orElse(subTabs.getTabs().get(0));
                    Label masterLabel = (Label)masterTab.getGraphic();
                    masterLabel.setText(event.getWallet().getLabel() != null ? event.getWallet().getLabel() : event.getWallet().getAutomaticName());
                    WalletIcon walletIcon = (WalletIcon)walletTab.getGraphic();
                    walletIcon.setWallet(event.getWallet());
                }
            }
        }
    }

    @Subscribe
    public void newWalletTransactions(NewWalletTransactionsEvent event) {
        if(Config.get().isNotifyNewTransactions() && getOpenWallets().containsKey(event.getWallet())) {
            for(Tab tab : tabs.getTabs()) {
                if(tab.getUserData() instanceof WalletTabData) {
                    TabPane subTabs = (TabPane)tab.getContent();
                    for(Tab subTab : subTabs.getTabs()) {
                        TabData tabData = (TabData)subTab.getUserData();
                        if(tabData instanceof WalletTabData walletTabData) {
                            if(walletTabData.getWallet().equals(event.getWallet()) && walletTabData.getWalletForm().lockedProperty().get()) {
                                return;
                            }
                        }
                    }
                }
            }

            List<BlockTransaction> blockTransactions = new ArrayList<>(event.getBlockTransactions());
            List<BlockTransaction> whirlpoolTransactions = event.getUnspentConfirmingWhirlpoolMixTransactions();
            blockTransactions.removeAll(whirlpoolTransactions);

            if(!whirlpoolTransactions.isEmpty()) {
                BlockTransaction blockTransaction = whirlpoolTransactions.get(0);
                String status;
                String walletName = event.getWallet().getMasterName() + " " + event.getWallet().getName().toLowerCase(Locale.ROOT);
                long value = blockTransaction.getTransaction().getOutputs().iterator().next().getValue();
                long mempoolValue = whirlpoolTransactions.stream().filter(tx -> tx.getHeight() <= 0).mapToLong(tx -> value).sum();
                long blockchainValue = whirlpoolTransactions.stream().filter(tx -> tx.getHeight() > 0).mapToLong(tx -> value).sum();

                if(mempoolValue > 0) {
                    status = "New " + walletName + " mempool transaction" + (mempoolValue > value ? "s: " : ": ") + event.getValueAsText(mempoolValue);
                } else {
                    status = "Confirming " + walletName + " transaction" + (blockchainValue > value ? "s: " : ": ") + event.getValueAsText(blockchainValue);
                }

                statusUpdated(new StatusEvent(status));
            }

            String text = null;
            if(blockTransactions.size() == 1) {
                BlockTransaction blockTransaction = blockTransactions.get(0);
                if(blockTransaction.getHeight() <= 0) {
                    text = "New mempool transaction: ";
                } else {
                    //Counted against the tip of the wallet's own chain. Where that is not known, nor a height stored, the transaction is
                    //still a confirmed one, and is said to be without a count
                    Integer tipHeight = getCurrentBlockHeight(event.getWallet().getCoin());
                    if(tipHeight == null) {
                        tipHeight = event.getWallet().getStoredBlockHeight();
                    }
                    int confirmations = tipHeight == null ? Integer.MAX_VALUE : blockTransaction.getConfirmations(tipHeight);
                    if(confirmations == 1) {
                        text = "First transaction confirmation: ";
                    } else if(confirmations <= BlockTransactionHash.BLOCKS_TO_CONFIRM) {
                        text = "Confirming transaction: ";
                    } else {
                        text = "Confirmed transaction: ";
                    }
                }

                text += event.getValueAsText(event.getTotalValue());
            } else if(blockTransactions.size() > 1) {
                if(event.getTotalBlockchainValue() > 0 && event.getTotalMempoolValue() > 0) {
                    text = "New transactions: " + event.getValueAsText(event.getTotalValue()) + " total";
                } else if(event.getTotalMempoolValue() > 0) {
                    text = "New mempool transactions: " + event.getValueAsText(event.getTotalMempoolValue()) + " total";
                } else {
                    text = "New transactions: " + event.getValueAsText(event.getTotalValue()) + " total";
                }
            }

            if(text != null) {
                Window.getWindows().forEach(window -> {
                    String notificationStyles = AppController.class.getResource("notificationpopup.css").toExternalForm();
                    if(!window.getScene().getStylesheets().contains(notificationStyles)) {
                        window.getScene().getStylesheets().add(notificationStyles);
                    }
                });

                String walletName = event.getWallet().getFullDisplayName();
                if(walletName.length() > 40) {
                    walletName = walletName.substring(0, 40) + "...";
                }

                Notifications notificationBuilder = Notifications.create()
                        .title(SparrowWallet.APP_NAME + " - " + walletName)
                        .text(text)
                        .graphic(new DialogImage(DialogImage.Type.SPARROW))
                        .hideAfter(Duration.seconds(15))
                        .position(Pos.TOP_RIGHT)
                        .threshold(5, Notifications.create().title(SparrowWallet.APP_NAME).text("Multiple new wallet transactions").graphic(new DialogImage(DialogImage.Type.SPARROW)))
                        .onAction(e -> selectTab(event.getWallet()));

                //If controlsfx can't find our window, we must set the window ourselves (unfortunately notification is then shown within this window)
                if(org.controlsfx.tools.Utils.getWindow(null) == null) {
                    notificationBuilder.owner(tabs.getScene().getWindow());
                }

                notificationBuilder.show();
                //The notification's close button shows only an icon
                Platform.runLater(() -> Window.getWindows().stream().filter(window -> window instanceof Popup && window.getScene() != null)
                        .map(window -> window.getScene().getRoot().lookup(".notification-bar .close-button")).filter(Objects::nonNull)
                        .forEach(closeButton -> closeButton.setAccessibleText("Close")));
            }
        }
    }

    @Subscribe
    public void statusUpdated(StatusEvent event) {
        statusBar.setText(event.getStatus());
        statusBar.setGraphic(event.getGraphic());

        if(wait != null && wait.getStatus() == Animation.Status.RUNNING) {
            wait.stop();
        }
        wait = new PauseTransition(Duration.seconds(event.getShowDuration()));
        wait.setOnFinished((e) -> {
            if(statusBar.getText().equals(event.getStatus())) {
                statusBar.setText("");
                statusBar.setGraphic(null);
            }
        });
        wait.play();
    }

    @Subscribe
    public void versionUpdated(VersionUpdatedEvent event) {
        Hyperlink versionUpdateLabel = new Hyperlink(SparrowWallet.APP_NAME + " " + event.getVersion() + " available");
        versionUpdateLabel.getStyleClass().add("version-hyperlink");
        versionUpdateLabel.setOnAction(event1 -> {
            AppServices.get().getApplication().getHostServices().showDocument(PROJECT_URL + "/releases");
        });

        Hyperlink existingUpdateLabel = null;
        for(Node node : statusBar.getRightItems()) {
            if(node instanceof Hyperlink) {
                existingUpdateLabel = (Hyperlink)node;
            }
        }

        if(existingUpdateLabel != null) {
            statusBar.getRightItems().remove(existingUpdateLabel);
        }

        statusBar.getRightItems().add(0, versionUpdateLabel);
    }

    @Subscribe
    public void timedWorker(TimedEvent event) {
        statusBar.setGraphic(null);
        if(event.getTimeMills() == 0) {
            if(statusTimeline != null && statusTimeline.getStatus() == Animation.Status.RUNNING) {
                statusTimeline.stop();
            }
            statusBar.setText("");
            statusBar.setProgress(event.getTimeMills());
        } else if(event.getTimeMills() < 0) {
            statusBar.setText(event.getStatus());
            statusBar.setProgress(event.getTimeMills());
        } else {
            statusBar.setText(event.getStatus());
            statusTimeline = new Timeline(
                    new KeyFrame(Duration.ZERO, new KeyValue(statusBar.progressProperty(), 0)),
                    new KeyFrame(Duration.millis(event.getTimeMills()), e -> {
                        statusBar.setText("");
                        statusBar.setGraphic(null);
                        statusBar.setProgress(0);
                    }, new KeyValue(statusBar.progressProperty(), 1))
            );
            statusTimeline.setCycleCount(1);
            statusTimeline.play();
        }
    }

    @Subscribe
    public void usbDevicesFound(UsbDeviceEvent event) {
        UsbStatusButton usbStatus = null;
        for(Node node : statusBar.getRightItems()) {
            if(node instanceof UsbStatusButton) {
                usbStatus = (UsbStatusButton)node;
            }
        }

        if(event.getDevices().isEmpty()) {
            if(usbStatus != null) {
                statusBar.getRightItems().removeAll(usbStatus);
            }
        } else {
            if(usbStatus == null) {
                usbStatus = new UsbStatusButton();
                statusBar.getRightItems().add(Math.max(statusBar.getRightItems().size() - 1, 0), usbStatus);
            } else {
                usbStatus.getItems().remove(0, usbStatus.getItems().size());
            }

            usbStatus.setDevices(event.getDevices());
        }
    }

    @Subscribe
    public void connectionStart(ConnectionStartEvent event) {
        if(!statusBar.getText().contains(TRYING_ANOTHER_SERVER_MESSAGE)) {
            statusUpdated(new StatusEvent(event.getStatus(), 120));
        }
        serverToggleStartAnimation();
        updateConnectionLabel(null);
    }

    @Subscribe
    public void connectionFailed(ConnectionFailedEvent event) {
        String status = CONNECTION_FAILED_PREFIX + event.getMessage();
        Hyperlink hyperlink = new Hyperlink("Server Settings");
        hyperlink.setOnAction(this::openServerSettings);
        statusUpdated(new StatusEvent(status, hyperlink));
        serverToggleStopAnimation();
        setTorIcon();
    }

    @Subscribe
    public void connection(ConnectionEvent event) {
        //Balances, history and confirmations are the server's word, for Electrum and Esplora alike: the status says so.
        //Asked of the coin the connection was made for, so that the server named is the one the words are about
        com.sparrowwallet.drongo.Coin connectionCoin = event.getCoin();
        statusUpdated(new StatusEvent(AppServices.connectedStatus(connectionCoin, event.getBlockHeight())));
        //The tooltip and the label show the coin in front: the height of another coin's chain is not put beside this one's server
        if(isFocusedCoin(connectionCoin)) {
            setServerToggleTooltip(event.getBlockHeight());
        }
        serverToggleStopAnimation();
        setTorIcon();
        configureSwitchServer();
    }

    @Subscribe
    public void disconnection(DisconnectionEvent event) {
        serverToggle.setDisable(false);
        if(!AppServices.isConnecting() && !AppServices.isConnected() && !statusBar.getText().startsWith(CONNECTION_FAILED_PREFIX) && !statusBar.getText().contains(TRYING_ANOTHER_SERVER_MESSAGE)) {
            statusUpdated(new StatusEvent("Disconnected (click toggle on the right to connect)", 240));
        }
        if(statusTimeline == null || statusTimeline.getStatus() != Animation.Status.RUNNING) {
            statusBar.setProgress(0);
        }
        //Only the wallets of the coin whose connection closed have stopped loading: the others load over connections that are still open
        for(Wallet wallet : getOpenWallets().keySet()) {
            if(event.getCoin() == null || wallet.getCoin() == event.getCoin()) {
                tabLabelStopAnimation(wallet);
            }
        }
        serverToggleStopAnimation();
        updateConnectionLabel(null);
    }

    //Whether a connection event is about the coin in front, which is the one the toggle, its tooltip and the connection label show. An event
    //that names no coin is taken to be, as every event was before they named one
    private static boolean isFocusedCoin(com.sparrowwallet.drongo.Coin eventCoin) {
        return eventCoin == null || eventCoin == com.sparrowwallet.drongo.Coin.getGlobal();
    }

    @Subscribe
    public void walletOpened(WalletOpenedEvent walletOpenedEvent) {
        if(!subTabsVisible && walletOpenedEvent.getWallet().getChildWallets().stream().anyMatch(childWallet -> !childWallet.isNested())) {
            subTabsVisible = true;
            setSubTabsVisible(true);
        }

        Wallet linkedPublicWallet = WalletLink.linkToOwnPublicWallet(walletOpenedEvent.getStorage(), walletOpenedEvent.getWallet());
        if(linkedPublicWallet != null) {
            EventManager.get().post(new WalletLinkChangedEvent(linkedPublicWallet));
        }
    }

    @Subscribe
    public void walletTabsClosed(WalletTabsClosedEvent event) {
        event.getClosedWalletTabData().stream().map(WalletTabData::getWallet).forEach(loadingWallets::remove);
        if(event.getClosedWalletTabData().stream().map(WalletTabData::getWallet).anyMatch(emptyLoadingWallets::remove) && emptyLoadingWallets.isEmpty()) {
            if(statusBar.getText().equals(LOADING_TRANSACTIONS_MESSAGE)) {
                statusBar.setText("");
            }
            if(statusTimeline == null || statusTimeline.getStatus() != Animation.Status.RUNNING) {
                statusBar.setProgress(0);
            }
        }
    }

     @Subscribe
    public void transactionReferences(TransactionReferencesEvent event) {
        if(AppServices.isConnected() && event instanceof TransactionReferencesStartedEvent) {
            tabLabelStartAnimation(event.getTransaction());
        } else {
            tabLabelStopAnimation(event.getTransaction());
        }
    }

    @Subscribe
    public void walletHistoryStarted(WalletHistoryStartedEvent event) {
        //A load is only started over the connection of the wallet's own coin
        if(AppServices.isConnected(event.getWallet().getCoin()) && getOpenWallets().containsKey(event.getWallet())) {
            if(event.getWalletNodes() == null && !event.getWallet().hasTransactions()) {
                statusUpdated(new StatusEvent(LOADING_TRANSACTIONS_MESSAGE, 120));
                if(statusTimeline == null || statusTimeline.getStatus() != Animation.Status.RUNNING) {
                    statusBar.setProgress(-1);
                    emptyLoadingWallets.add(event.getWallet());
                }
            }
            loadingWallets.add(event.getWallet());
            tabLabelStartAnimation(event.getWallet());
        }
    }

    @Subscribe
    public void walletHistoryFinished(WalletHistoryFinishedEvent event) {
        if(getOpenWallets().containsKey(event.getWallet())) {
            if(statusBar.getText().equals(LOADING_TRANSACTIONS_MESSAGE)) {
                statusBar.setText("");
            }
            if(statusTimeline == null || statusTimeline.getStatus() != Animation.Status.RUNNING) {
                statusBar.setProgress(0);
            }
            emptyLoadingWallets.remove(event.getWallet());
            loadingWallets.remove(event.getWallet());
            tabLabelStopAnimation(event.getWallet());
            tabs.getTabs().stream().filter(tab -> tab.getUserData() instanceof WalletTabData && ((WalletTabData)tab.getUserData()).getWallet() == event.getWallet()).forEach(this::tabLabelRemoveFailure);
        }
    }

    @Subscribe
    public void walletHistoryFailed(WalletHistoryFailedEvent event) {
        walletHistoryFinished(new WalletHistoryFinishedEvent(event.getWallet()));
        tabs.getTabs().stream().filter(tab -> tab.getUserData() instanceof WalletTabData && ((WalletTabData) tab.getUserData()).getWallet() == event.getWallet()).forEach(this::tabLabelAddFailure);
        if(getOpenWallets().containsKey(event.getWallet())) {
            //The server that failed the load is the wallet's own coin's, which is the one another is tried for
            com.sparrowwallet.drongo.Coin failedCoin = event.getCoin() == null ? event.getWallet().getCoin() : event.getCoin();
            if(AppServices.isConnected(failedCoin)) {
                statusUpdated(new StatusEvent("Error retrieving wallet history" + (AppServices.getServerType(failedCoin) == ServerType.PUBLIC_ELECTRUM_SERVER ? ", " + TRYING_ANOTHER_SERVER_MESSAGE : "")));
            }
        }
    }

    @Subscribe
    public void cormorantSyncStatus(CormorantSyncStatusEvent event) {
        serverToggle.setDisable(false);
        if((AppServices.isConnecting() || AppServices.isConnected()) && !event.isCompleted()) {
            statusUpdated(new StatusEvent("Syncing... (" + event.getProgress() + "% complete, synced to " + event.getTipAsString() + ")"));
            if(event.getProgress() > 0 && (statusTimeline == null || statusTimeline.getStatus() != Animation.Status.RUNNING)) {
                statusBar.setProgress((double)event.getProgress() / 100);
            }
        }
    }

    @Subscribe
    public void cormorantScanStatus(CormorantScanStatusEvent event) {
        serverToggle.setDisable(true);
        if((AppServices.isConnecting() || AppServices.isConnected()) && !event.isCompleted()) {
            statusUpdated(new StatusEvent("Scanning... (" + event.getProgress() + "% complete" + (event.getRemainingAsString().isEmpty() ? ")" : ", " + event.getRemainingAsString() + " remaining)")));
            if(event.getProgress() > 0 && (statusTimeline == null || statusTimeline.getStatus() != Animation.Status.RUNNING)) {
                statusBar.setProgress((double)event.getProgress() / 100);
            }
        } else if(event.isCompleted()) {
            serverToggle.setDisable(false);
            statusBar.setProgress(0);
            if(statusBar.getText().startsWith("Scanning...")) {
                statusBar.setText("");
            }
        }
    }

    @Subscribe
    public void cormorantPruneStatus(CormorantPruneStatusEvent event) {
        if(event.legacyWalletExists() && Config.get().getCoreServer().getProtocol() != Protocol.HTTPS) {
            Optional<ButtonType> optButtonType = AppServices.showErrorDialog("Error importing Litecoin Core descriptor wallet",
                    "The connected node is pruned at " + event.getPruneDateAsString() + ", but the wallet birthday for " + event.getWallet().getFullDisplayName() + " is set to " + event.getScanDateAsString() + ".\n\n" +
                            "Do you want to try using the existing legacy Litecoin Core wallet?", ButtonType.YES, ButtonType.NO);
            if(optButtonType.isPresent() && optButtonType.get() == ButtonType.YES) {
                Config.get().setUseLegacyCoreWallet(true);
                onlineProperty().set(false);
                Platform.runLater(() -> onlineProperty().set(true));
            }
        } else {
            AppServices.showErrorDialog("Error importing Litecoin Core descriptor wallet",
                    "The connected node is pruned at " + event.getPruneDateAsString() + ", but the wallet birthday for " + event.getWallet().getFullDisplayName() + " is set to " + event.getScanDateAsString() + ".");
        }
    }

    @Subscribe
    public void cormorantImportStatus(CormorantImportStatusEvent event) {
        String walletNames = event.getWallets().stream().map(Wallet::getFullDisplayName).collect(Collectors.joining(", "));
        AppServices.showErrorDialog("Error importing Litecoin Core descriptors",
                "Litecoin Core did not import " + (walletNames.isEmpty() ? "one or more descriptors" : "the descriptors for " + walletNames) + ":\n\n" + event.getErrorMessage() + "\n\n" +
                        "Transactions and balances may be incomplete until the import succeeds.");
    }

    @Subscribe
    public void bwtBootStatus(BwtBootStatusEvent event) {
        serverToggle.setDisable(true);
        if(AppServices.isConnecting()) {
            statusUpdated(new StatusEvent(event.getStatus(), 60));
            if(statusTimeline == null || statusTimeline.getStatus() != Animation.Status.RUNNING) {
                statusBar.setProgress(0.01);
            }
        }
    }

    @Subscribe
    public void bwtSyncStatus(BwtSyncStatusEvent event) {
        serverToggle.setDisable(false);
        if((AppServices.isConnecting() || AppServices.isConnected()) && !event.isCompleted()) {
            statusUpdated(new StatusEvent("Syncing... (" + event.getProgress() + "% complete, synced to " + event.getTipAsString() + ")"));
            if(event.getProgress() > 0 && (statusTimeline == null || statusTimeline.getStatus() != Animation.Status.RUNNING)) {
                statusBar.setProgress((double)event.getProgress() / 100);
            }
        }
    }

    @Subscribe
    public void bwtScanStatus(BwtScanStatusEvent event) {
        serverToggle.setDisable(true);
        if((AppServices.isConnecting() || AppServices.isConnected()) && !event.isCompleted()) {
            statusUpdated(new StatusEvent("Scanning... (" + event.getProgress() + "% complete, " + event.getRemainingAsString() + " remaining)"));
            if(event.getProgress() > 0 && (statusTimeline == null || statusTimeline.getStatus() != Animation.Status.RUNNING)) {
                statusBar.setProgress((double)event.getProgress() / 100);
            }
        }
    }

    @Subscribe
    public void bwtReadyStatus(BwtReadyStatusEvent event) {
        serverToggle.setDisable(false);
        if(statusTimeline == null || statusTimeline.getStatus() != Animation.Status.RUNNING) {
            statusBar.setProgress(0);
        }
    }

    @Subscribe
    public void torBootStatus(TorBootStatusEvent event) {
        serverToggle.setDisable(true);
        statusUpdated(new StatusEvent(event.getStatus(), 120));
        setTorIcon();
    }

    @Subscribe
    public void torFailedStatus(TorFailedStatusEvent event) {
        serverToggle.setDisable(false);
        statusUpdated(new StatusEvent(event.getStatus()));
        setTorIcon();
    }

    @Subscribe
    public void torReadyStatus(TorReadyStatusEvent event) {
        serverToggle.setDisable(false);
        statusUpdated(new StatusEvent(event.getStatus()));
        setTorIcon();
    }

    @Subscribe
    public void newBlock(NewBlockEvent event) {
        //Several chains announce blocks now, and the height shown is that of the coin in front
        if(isFocusedCoin(event.getCoin())) {
            setServerToggleTooltip(event.getHeight());
        }
    }

    @Subscribe
    public void viewWallet(ViewWalletEvent event) {
        if(tabs.getScene().getWindow().equals(event.getWindow())) {
            for(Tab tab : tabs.getTabs()) {
                if(tab.getUserData() instanceof WalletTabData) {
                    TabPane subTabs = (TabPane)tab.getContent();
                    for(Tab subTab : subTabs.getTabs()) {
                        WalletTabData walletTabData = (WalletTabData)subTab.getUserData();
                        if(event.getStorage().getWalletId(event.getWallet()).equals(walletTabData.getWalletForm().getWalletId())) {
                            tabs.getSelectionModel().select(tab);
                            subTabs.getSelectionModel().select(subTab);
                            return;
                        }
                    }
                }
            }

            for(Tab tab : tabs.getTabs()) {
                if(tab.getUserData() instanceof WalletTabData) {
                    TabPane subTabs = (TabPane)tab.getContent();
                    for(Tab subTab : subTabs.getTabs()) {
                        WalletTabData walletTabData = (WalletTabData)subTab.getUserData();
                        if(event.getStorage().getWalletFile().equals(walletTabData.getStorage().getWalletFile())) {
                            tabs.getSelectionModel().select(tab);
                            subTabs.getSelectionModel().select(subTab);
                            return;
                        }
                    }
                }
            }
        }
    }

    @Subscribe
    public void viewTransaction(ViewTransactionEvent event) {
        if(tabs.getScene().getWindow().equals(event.getWindow())) {
            if(event.getBlockTransaction() != null) {
                addTransactionTab(event.getBlockTransaction(), event.getInitialView(), event.getInitialIndex());
            } else if(verifyTransactionContext(event.getContextPsbt(), event.getTransaction(), null, "scanned")) {
                addTransactionTab(event.getTransaction(), event.getInitialView(), event.getInitialIndex());
            }
        }
    }

    @Subscribe
    public void viewPSBT(ViewPSBTEvent event) {
        if(tabs.getScene().getWindow().equals(event.getWindow())) {
            if(verifyTransactionContext(event.getContextPsbt(), null, event.getPsbt(), "scanned")) {
                addTransactionTab(event.getLabel(), event.getFile(), event.getPsbt());
            }
        }
    }

    @Subscribe
    public void bitcoinUnitChanged(BitcoinUnitChangedEvent event) {
        Optional<Toggle> selectedToggle = bitcoinUnit.getToggles().stream().filter(toggle -> event.getBitcoinUnit().equals(toggle.getUserData())).findFirst();
        selectedToggle.ifPresent(toggle -> bitcoinUnit.selectToggle(toggle));
        bitcoinUnit.getToggles().forEach(toggle -> {
            RadioMenuItem menuItem = (RadioMenuItem)toggle;
            if(List.of(BitcoinUnit.AUTO, BitcoinUnit.SATOSHIS).contains(event.getBitcoinUnit()) && BitcoinUnit.BTC.equals(toggle.getUserData()) || (event.getBitcoinUnit() == BitcoinUnit.BTC && BitcoinUnit.SATOSHIS.equals(toggle.getUserData()))) {
                menuItem.setAccelerator(new KeyCodeCombination(KeyCode.B, KeyCombination.SHORTCUT_DOWN));
            } else {
                menuItem.setAccelerator(null);
            }
        });
    }

    @Subscribe
    public void unitFormatChanged(UnitFormatChangedEvent event) {
        Optional<Toggle> selectedToggle = unitFormat.getToggles().stream().filter(toggle -> event.getUnitFormat().equals(toggle.getUserData())).findFirst();
        selectedToggle.ifPresent(toggle -> unitFormat.selectToggle(toggle));
    }

    @Subscribe
    public void openWalletsInNewWindowsStatusChanged(OpenWalletsNewWindowsStatusEvent event) {
        openWalletsInNewWindows.setSelected(event.isOpenWalletsInNewWindows());
    }

    @Subscribe
    public void hideEmptyUsedAddressesStatusChanged(HideEmptyUsedAddressesStatusEvent event) {
        hideEmptyUsedAddresses.setSelected(event.isHideEmptyUsedAddresses());
    }

    @Subscribe
    public void hideAmountsStatusChanged(HideAmountsStatusEvent event) {
        hideAmounts.setSelected(event.isHideAmounts());
    }

    @Subscribe
    public void requestOpenWallets(RequestOpenWalletsEvent event) {
        EventManager.get().post(new OpenWalletsEvent(tabs.getScene().getWindow(), getOpenWalletTabData()));
    }

    @Subscribe
    public void requestWalletOpen(RequestWalletOpenEvent event) {
        if(tabs.getScene().getWindow().equals(event.getWindow())) {
            if(event.getFile() != null) {
                Optional<Tab> optExisting = tabs.getTabs().stream().filter(tab -> tab.getUserData() instanceof WalletTabData walletTabData && isSameFile(walletTabData.getStorage().getWalletFile(), event.getFile())).findFirst();
                if(optExisting.isPresent()) {
                    //Already open (for example restored at startup and also passed as an argument). Closing the tab and
                    //reopening races the asynchronous close of its database, which on Windows still holds the file lock.
                    tabs.getSelectionModel().select(optExisting.get());
                    return;
                }
                openWalletFile(event.getFile(), true);
            } else {
                openWallet(true);
            }
        }
    }

    @Subscribe
    public void requestTransactionOpen(RequestTransactionOpenEvent event) {
        if(tabs.getScene().getWindow().equals(event.getWindow())) {
            if(event.getFile() != null) {
                openTransactionFile(event.getFile(), event.getContextPsbt());
            } else {
                openTransactionFromFile(null, event.getContextPsbt());
            }
        }
    }

    @Subscribe
    public void requestVerifyDownloadOpen(RequestVerifyDownloadEvent event) {
        if(tabs.getScene().getWindow().equals(event.getWindow())) {
            verifyDownload(new ActionEvent(event.getFile(), rootStack));
        }
    }

    @Subscribe
    public void requestSendToMany(RequestSendToManyEvent event) {
        sendToMany(event.getPayments());
    }

    @Subscribe
    public void functionAction(FunctionActionEvent event) {
        selectTab(event.getWallet());
    }

    @Subscribe
    public void childWalletsAdded(ChildWalletsAddedEvent event) {
        Storage storage = AppServices.get().getOpenWallets().get(event.getWallet());
        if(storage == null) {
            throw new IllegalStateException("Cannot find storage for master wallet");
        }

        for(Wallet childWallet : event.getChildWallets()) {
            addWalletTab(storage, childWallet);
        }
    }

    @Subscribe
    public void walletLock(WalletLockEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null && selectedWalletForm.getMasterWallet().equals(event.getWallet())) {
            lockWallet.setDisable(true);
            exportWallet.setDisable(true);
            showPayNym.setDisable(true);
        }

        lockAllWallets.setDisable(allWalletsLocked(event.getWallet()));
    }

    @Subscribe
    public void walletUnlock(WalletUnlockEvent event) {
        WalletForm selectedWalletForm = getSelectedWalletForm();
        if(selectedWalletForm != null && selectedWalletForm.getMasterWallet().equals(event.getWallet())) {
            lockWallet.setDisable(false);
            exportWallet.setDisable(!event.getWallet().isValid());
            showPayNym.setDisable(exportWallet.isDisable() || !selectedWalletForm.getWallet().hasPaymentCode());
            lockAllWallets.setDisable(false);
        }
    }

    @Subscribe
    public void walletConfigChanged(WalletConfigChangedEvent event) {
        for(Tab tab : tabs.getTabs()) {
            if(tab.getUserData() instanceof WalletTabData walletTabData) {
                if(walletTabData.getWallet() == event.getWallet()) {
                    WalletIcon walletIcon = (WalletIcon)tab.getGraphic();
                    walletIcon.refresh();
                }
            }
        }
    }

    @Subscribe
    public void webcamResolutionChanged(WebcamResolutionChangedEvent event) {
        useHdCameraResolutionProperty.set(event.getResolution().isWidescreenAspect());
    }

    @Subscribe
    public void webcamMirroredChanged(WebcamMirroredChangedEvent event) {
        mirrorCameraImageProperty.set(event.isMirrored());
    }
}
