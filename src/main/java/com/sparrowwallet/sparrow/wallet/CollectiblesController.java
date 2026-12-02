package com.sparrowwallet.sparrow.wallet;

import com.google.common.eventbus.Subscribe;
import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.ordinals.InscriptionMint;
import com.sparrowwallet.drongo.wallet.BlockTransactionHashIndex;
import com.sparrowwallet.drongo.wallet.PendingMint;
import com.sparrowwallet.drongo.wallet.Status;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.AppServices;
import com.sparrowwallet.sparrow.EventManager;
import com.sparrowwallet.sparrow.event.CollectiblesUpdatedEvent;
import com.sparrowwallet.sparrow.event.NewBlockEvent;
import com.sparrowwallet.sparrow.event.StatusEvent;
import com.sparrowwallet.sparrow.event.WalletHistoryChangedEvent;
import com.sparrowwallet.sparrow.event.WalletPendingMintsChangedEvent;
import com.sparrowwallet.sparrow.event.WalletUtxoStatusChangedEvent;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.sparrow.net.ord.OrdClient;
import com.sparrowwallet.sparrow.net.ord.OrdInscription;
import com.sparrowwallet.sparrow.net.ord.OrdOutput;
import com.sparrowwallet.sparrow.net.ord.OrdServer;
import com.sparrowwallet.sparrow.net.ord.RuneBalance;
import com.sparrowwallet.sparrow.settings.SettingsDialog;
import com.sparrowwallet.sparrow.settings.SettingsGroup;
import com.sparrowwallet.sparrow.wallet.collectibles.CollectibleCoins;
import com.sparrowwallet.sparrow.wallet.collectibles.CollectibleSend;
import com.sparrowwallet.sparrow.wallet.collectibles.CollectibleSendDialog;
import com.sparrowwallet.sparrow.wallet.collectibles.CollectiblesManager;
import com.sparrowwallet.sparrow.wallet.collectibles.InscriptionPreview;
import com.sparrowwallet.sparrow.wallet.collectibles.DoginalsFlow;
import com.sparrowwallet.sparrow.wallet.collectibles.MintFlow;
import com.sparrowwallet.sparrow.wallet.collectibles.EtchRuneDialog;
import com.sparrowwallet.sparrow.wallet.collectibles.MintInscriptionDialog;
import com.sparrowwallet.sparrow.wallet.collectibles.MintRuneDialog;
import com.sparrowwallet.sparrow.wallet.collectibles.MoveInDialog;
import com.sparrowwallet.sparrow.wallet.collectibles.ReleaseDialog;
import com.sparrowwallet.sparrow.wallet.collectibles.TaprootWallets;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.TilePane;
import javafx.scene.layout.VBox;

import java.net.URL;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The inscriptions (and, on Litecoin, runes) held by a wallet and the other open wallets of the same coin and seed
 * (an MWEB view shows its public side). What is shown comes from CollectiblesManager's last check; inscription details and
 * content are fetched when first shown and cached.
 */
public class CollectiblesController extends WalletFormController implements Initializable {
    private static final double TILE_SIZE = 120;
    private static final double DETAIL_SIZE = 260;
    private static final int CACHE_SIZE = 64;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());
    private static final ExecutorService fetcher = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Inscription content");
        thread.setDaemon(true);
        return thread;
    });
    //Inscription details and content never change; keyed by server URL and id
    private static final Map<String, Details> details = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Details> eldest) {
            return size() > CACHE_SIZE;
        }
    });

    @FXML
    private Label statusLabel;

    @FXML
    private Button preferencesButton;

    @FXML
    private Button refreshButton;

    @FXML
    private Button moveInButton;

    @FXML
    private MenuButton mintButton;

    @FXML
    private TabPane tabs;

    @FXML
    private Tab runesTab;

    @FXML
    private Tab pendingTab;

    @FXML
    private TableView<PendingMint> pendingTable;

    @FXML
    private Button finishButton;

    @FXML
    private Button forgetButton;

    @FXML
    private TilePane inscriptionTiles;

    @FXML
    private VBox detailPane;

    @FXML
    private TableView<RuneRow> runesTable;

    @FXML
    private Label emptyLabel;

    @FXML
    private Button sendRunesButton;

    private String selectedId;

    //Etchings already announced as ready to reveal, so the status bar says it once
    private final Set<com.sparrowwallet.drongo.protocol.Sha256Hash> announcedReady = new HashSet<>();

    private record Holding(Wallet wallet, BlockTransactionHashIndex utxo, OrdOutput output, String serverUrl) {
    }

    //minted: "Minted in block N (date)" for an inscription the built-in tracker found, which has no number; else null
    private record Details(OrdInscription inscription, byte[] content, String error, String minted) {
        Details(OrdInscription inscription, byte[] content, String error) {
            this(inscription, content, error, null);
        }
    }

    static final String TOKEN_NOTICE = "Token balances need the Public or Your own indexer";

    /** Where an inscription without a number is shown: its mint block and the block's date (UTC). */
    static String mintedLabel(int height, long time) {
        return String.format(java.util.Locale.ROOT, "Minted in block %,d (%s)", height,
                java.time.LocalDate.ofInstant(java.time.Instant.ofEpochSecond(time), java.time.ZoneOffset.UTC));
    }

    public record RuneRow(String name, String symbol, String balance, List<String> outpoints) {
    }

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        EventManager.get().register(this);
    }

    @Override
    public void initializeView() {
        preferencesButton.managedProperty().bind(preferencesButton.visibleProperty());
        emptyLabel.managedProperty().bind(emptyLabel.visibleProperty());
        preferencesButton.setOnAction(event -> {
            SettingsDialog settingsDialog = new SettingsDialog(SettingsGroup.SERVER);
            settingsDialog.initOwner(preferencesButton.getScene().getWindow());
            settingsDialog.showAndWait();
        });
        refreshButton.setOnAction(event -> holdingWallets().forEach(CollectiblesManager.get()::refresh));
        //Runes and moving in from an ord-litecoin wallet are Litecoin's; the other coins show, send and mint inscriptions
        Coin coin = getWalletForm().getWallet().getCoin();
        moveInButton.managedProperty().bind(moveInButton.visibleProperty());
        moveInButton.setVisible(CollectibleCoins.hasRunes(coin));
        mintButton.managedProperty().bind(mintButton.visibleProperty());
        mintButton.setVisible(CollectibleCoins.canMint(coin));
        sendRunesButton.setVisible(CollectibleCoins.hasRunes(coin));
        if(!CollectibleCoins.hasRunes(coin)) {
            tabs.getTabs().remove(runesTab);
        }
        if(!CollectibleCoins.canMint(coin)) {
            tabs.getTabs().remove(pendingTab);
        }
        moveInButton.setOnAction(event -> MoveInDialog.start(moveInButton.getScene().getWindow(), getWalletForm()));
        MenuItem mintInscription = new MenuItem("Inscription...");
        mintInscription.setOnAction(event -> MintInscriptionDialog.start(mintButton.getScene().getWindow(), getWalletForm()));
        MenuItem mintRune = new MenuItem("Rune...");
        mintRune.setOnAction(event -> {
            RuneRow selected = runesTable.getSelectionModel().getSelectedItem();
            MintRuneDialog.start(mintButton.getScene().getWindow(), getWalletForm(), selected == null ? null : selected.name());
        });
        MenuItem etchRune = new MenuItem("Etch rune...");
        etchRune.setOnAction(event -> EtchRuneDialog.start(mintButton.getScene().getWindow(), getWalletForm()));
        if(CollectibleCoins.hasRunes(coin)) {
            mintButton.getItems().setAll(mintInscription, mintRune, etchRune);
        } else {
            mintButton.getItems().setAll(mintInscription);
        }
        initializePending();

        TableColumn<RuneRow, String> name = new TableColumn<>("Rune");
        name.setCellValueFactory(row -> new ReadOnlyStringWrapper(row.getValue().name()));
        TableColumn<RuneRow, String> symbol = new TableColumn<>("Symbol");
        symbol.setCellValueFactory(row -> new ReadOnlyStringWrapper(row.getValue().symbol()));
        TableColumn<RuneRow, String> balance = new TableColumn<>("Balance");
        balance.setCellValueFactory(row -> new ReadOnlyStringWrapper(row.getValue().balance()));
        TableColumn<RuneRow, String> outputs = new TableColumn<>("Outputs");
        outputs.setCellValueFactory(row -> new ReadOnlyStringWrapper(String.valueOf(row.getValue().outpoints().size())));
        outputs.setCellFactory(column -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
                RuneRow row = empty || getTableRow() == null ? null : getTableRow().getItem();
                setTooltip(row == null ? null : new Tooltip(String.join("\n", row.outpoints())));
            }
        });
        runesTable.getColumns().setAll(List.of(name, symbol, balance, outputs));
        runesTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        runesTable.setPlaceholder(new Label("No runes found"));
        sendRunesButton.disableProperty().bind(runesTable.getSelectionModel().selectedItemProperty().isNull());
        sendRunesButton.setOnAction(event -> CollectibleSendDialog.sendRunes(sendRunesButton.getScene().getWindow(), holdingWallets(),
                runesTable.getSelectionModel().getSelectedItem().name()));

        showDetail(null);
        refresh();
    }

    /** The wallets whose holdings this view shows: see {@link #holdingWallets(Wallet, Collection, Wallet)}. */
    private List<Wallet> holdingWallets() {
        Wallet wallet = getWalletForm().getWallet();
        Wallet linkedPublic = wallet.getScriptType() == ScriptType.MWEB ? WalletLink.getPublicWallet(wallet) : null;
        return holdingWallets(wallet, AppServices.get().getOpenWallets().keySet(), linkedPublic);
    }

    /**
     * The open wallet itself (or, for an MWEB view, its linked public wallet, or the public wallet it is a child of),
     * plus every other open wallet of the same coin and seed, such as the taproot wallet minted inscriptions land in.
     */
    static List<Wallet> holdingWallets(Wallet open, Collection<Wallet> openWallets, Wallet linkedPublic) {
        Wallet base = open;
        if(open.getScriptType() == ScriptType.MWEB) {
            base = linkedPublic != null ? linkedPublic : (open.isMasterWallet() ? null : open.getMasterWallet());
        }
        String fingerprint = fingerprint(base != null ? base : open);
        Coin coin = open.getCoin();
        List<Wallet> wallets = new ArrayList<>();
        if(base != null && isHolder(base)) {
            wallets.add(base);
        }
        for(Wallet wallet : openWallets) {
            if(isHolder(wallet) && wallet.getCoin() == coin && !wallets.contains(wallet) && fingerprint != null && fingerprint.equals(fingerprint(wallet))) {
                wallets.add(wallet);
            }
        }
        return wallets;
    }

    private static boolean isHolder(Wallet wallet) {
        return CollectibleCoins.isHolder(wallet);
    }

    private static String fingerprint(Wallet wallet) {
        if(wallet.getKeystores().isEmpty() || wallet.getKeystores().getFirst().getKeyDerivation() == null) {
            return null;
        }
        return wallet.getKeystores().getFirst().getKeyDerivation().getMasterFingerprint();
    }

    @Subscribe
    public void collectiblesUpdated(CollectiblesUpdatedEvent event) {
        if(holdingWallets().contains(event.getWallet())) {
            Platform.runLater(this::refresh);
        }
    }

    @Subscribe
    public void walletPendingMintsChanged(WalletPendingMintsChangedEvent event) {
        Platform.runLater(this::refreshPending);
    }

    @Subscribe
    public void newBlock(NewBlockEvent event) {
        Platform.runLater(this::refreshPending);
    }

    //A new block reaches this view before the wallet learns its commit is in it, so confirmations count from the history update
    @Subscribe
    public void walletHistoryChanged(WalletHistoryChangedEvent event) {
        if(holdingWallets().contains(event.getWallet())) {
            Platform.runLater(this::refreshPending);
        }
    }

    private Optional<Wallet> taprootWallet() {
        return TaprootWallets.find(getWalletForm().getWallet(), AppServices.get().getOpenWallets().keySet());
    }

    private void initializePending() {
        TableColumn<PendingMint, String> kind = new TableColumn<>("Kind");
        kind.setCellValueFactory(row -> new ReadOnlyStringWrapper(switch(row.getValue().getKind()) {
            case ETCH -> "Etch";
            case INSCRIPTION -> "Inscription";
            case DOGINAL -> "Doginal";
        }));
        TableColumn<PendingMint, String> what = new TableColumn<>("Content");
        what.setCellValueFactory(row -> new ReadOnlyStringWrapper(row.getValue().getEtching() != null ? row.getValue().getEtching().name().toString() : row.getValue().getContentType()));
        TableColumn<PendingMint, String> commit = new TableColumn<>("Commit");
        commit.setCellValueFactory(row -> new ReadOnlyStringWrapper(row.getValue().getCommitTxid().toString().substring(0, 16) + "…"));
        TableColumn<PendingMint, String> status = new TableColumn<>("Status");
        status.setCellValueFactory(row -> new ReadOnlyStringWrapper(pendingStatus(row.getValue())));
        pendingTable.getColumns().setAll(List.of(kind, what, commit, status));
        pendingTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        pendingTable.setPlaceholder(new Label("No pending mints"));
        finishButton.disableProperty().bind(pendingTable.getSelectionModel().selectedItemProperty().isNull());
        forgetButton.disableProperty().bind(pendingTable.getSelectionModel().selectedItemProperty().isNull());
        if(doginals()) {
            //A Doginals mint is finished batch by batch, or ended, never forgotten: its chain holds the wallet's coins
            finishButton.setText("Continue mint...");
            forgetButton.setText("End mint...");
            finishButton.setOnAction(event -> DoginalsFlow.continueMint(finishButton.getScene().getWindow(), getWalletForm().getWallet(),
                    pendingTable.getSelectionModel().getSelectedItem(), message -> MintInscriptionDialog.showDone(finishButton.getScene().getWindow(), message)));
            forgetButton.setOnAction(event -> DoginalsFlow.end(forgetButton.getScene().getWindow(), getWalletForm().getWallet(), pendingTable.getSelectionModel().getSelectedItem()));
        } else {
            finishButton.setOnAction(event -> finishSelected());
            forgetButton.setOnAction(event -> taprootWallet().ifPresent(taproot -> MintFlow.forget(taproot, pendingTable.getSelectionModel().getSelectedItem())));
        }
        refreshPending();
    }

    private boolean doginals() {
        return DoginalsFlow.usesDoginals(getWalletForm().getWallet().getCoin());
    }

    private String pendingStatus(PendingMint mint) {
        if(mint.getKind() == PendingMint.Kind.DOGINAL) {
            return DoginalsFlow.status(mint, DoginalsFlow.pendingHolder(getWalletForm().getWallet()));
        }
        int confirmations = MintFlow.confirmations(holdingWallets(), mint.getCommitTxid());
        if(mint.getKind() == PendingMint.Kind.ETCH) {
            return confirmations >= InscriptionMint.COMMIT_CONFIRMATIONS ? "Ready to reveal"
                    : "Commit " + confirmations + " of " + InscriptionMint.COMMIT_CONFIRMATIONS + " confirmations";
        }
        return confirmations == 0 ? "Commit unconfirmed, ready to reveal" : "Commit confirmed, ready to reveal";
    }

    private void refreshPending() {
        List<PendingMint> pending = doginals()
                ? DoginalsFlow.pendingHolder(getWalletForm().getWallet()).getPendingMints().stream().filter(mint -> mint.getKind() == PendingMint.Kind.DOGINAL).toList()
                : taprootWallet().map(MintFlow::pendingHolder).map(Wallet::getPendingMints).map(List::copyOf).orElse(List.of());
        pendingTable.getItems().setAll(pending);
        pendingTable.refresh();
        for(PendingMint mint : pending) {
            if(mint.getKind() == PendingMint.Kind.ETCH && MintFlow.confirmations(holdingWallets(), mint.getCommitTxid()) >= InscriptionMint.COMMIT_CONFIRMATIONS
                    && announcedReady.add(mint.getCommitTxid())) {
                EventManager.get().post(new StatusEvent("The etching of " + mint.getEtching().name() + " is ready to reveal: finish it from Collectibles > Pending mints."));
            }
        }
        pendingTab.setText(pending.isEmpty() ? "Pending mints" : "Pending mints (" + pending.size() + ")");
    }

    private void finishSelected() {
        PendingMint mint = pendingTable.getSelectionModel().getSelectedItem();
        Optional<Wallet> taproot = taprootWallet();
        if(mint == null || taproot.isEmpty()) {
            return;
        }
        javafx.stage.Window owner = finishButton.getScene().getWindow();
        byte[] content = null;
        boolean defaultEtch = false;
        if(mint.getKind() == PendingMint.Kind.ETCH) {
            try {
                MintFlow.rebuild(mint, taproot.get(), null);
                defaultEtch = true;
            } catch(IllegalArgumentException e) {
                //The etching was inscribed with content of its own
            }
        }
        if(!defaultEtch) {
            Optional<byte[]> chosen = MintInscriptionDialog.askContent(owner, mint);
            if(chosen.isEmpty()) {
                return;
            }
            content = chosen.get();
        }
        MintFlow.finish(owner, taproot.get(), mint, content, message -> MintInscriptionDialog.showDone(owner, message));
    }

    @Subscribe
    public void walletUtxoStatusChanged(WalletUtxoStatusChangedEvent event) {
        if(holdingWallets().contains(event.getWallet())) {
            Platform.runLater(this::refresh);
        }
    }

    private void refresh() {
        List<Wallet> wallets = holdingWallets();
        List<String> off = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        //One line per server, with its latest check
        Map<String, java.time.Instant> checked = new LinkedHashMap<>();
        boolean noRuneIndex = false;
        boolean builtIn = false;
        Set<String> lagNotices = new LinkedHashSet<>();
        Map<String, Holding> inscriptions = new LinkedHashMap<>();
        Map<String, RuneBalance> runeTotals = new TreeMap<>();
        Map<String, List<String>> runeOutputs = new HashMap<>();

        for(Wallet wallet : wallets) {
            String url = CollectiblesManager.serverUrl(wallet);
            CollectiblesManager.Snapshot snapshot = CollectiblesManager.get().getSnapshot(wallet);
            boolean tracked = com.sparrowwallet.drongo.ordinals.track.ChainRules.covers(wallet.getCoin());
            if(url == null && !tracked) {
                off.add(wallet.getFullDisplayName());
                continue;
            }
            if(url == null) {
                builtIn = true;
            }
            if(snapshot == null || !snapshot.enabled()) {
                continue;
            }
            if(!snapshot.runesIndexed()) {
                noRuneIndex = true;
            }
            if(snapshot.chainProblem() != null) {
                errors.add(snapshot.serverHost() + " not used: " + snapshot.chainProblem() + ". Outputs not yet checked count as unknown.");
            } else if(snapshot.error() != null) {
                errors.add("Could not reach " + snapshot.serverHost() + ": " + snapshot.error() + ". Outputs not yet checked count as unknown.");
            } else {
                checked.merge(snapshot.serverHost() == null ? "the built-in tracker" : snapshot.serverHost(), snapshot.checkedAt(), (a, b) -> a.isAfter(b) ? a : b);
                if(snapshot.lagNotice() != null) {
                    lagNotices.add(snapshot.lagNotice());
                }
            }
            if(snapshot.indexerNotice() != null) {
                lagNotices.add(snapshot.indexerNotice() + ".");
            }
            for(BlockTransactionHashIndex utxo : wallet.getWalletUtxos().keySet()) {
                OrdOutput output = snapshot.answers().get(utxo.toString());
                if(output == null || !output.carries()) {
                    continue;
                }
                for(String id : output.inscriptions()) {
                    inscriptions.putIfAbsent(id, new Holding(wallet, utxo, output, url));
                }
                for(Map.Entry<String, RuneBalance> rune : output.runes().entrySet()) {
                    runeTotals.merge(rune.getKey(), rune.getValue(), RuneBalance::add);
                    runeOutputs.computeIfAbsent(rune.getKey(), k -> new ArrayList<>()).add(utxo.toString());
                }
            }
        }

        Coin coin = getWalletForm().getWallet().getCoin();
        boolean runes = CollectibleCoins.hasRunes(coin);
        String collectibles = runes ? "inscriptions and runes" : "inscriptions";
        if(!off.isEmpty()) {
            statusLabel.setText("Inscription checks are off. Turn them on in Preferences > Server > Inscriptions. Until then, " + collectibles + " in "
                    + (off.size() == 1 ? "this wallet are" : "these wallets are") + " not protected.");
        } else if(!errors.isEmpty()) {
            statusLabel.setText(errors.getFirst());
        } else if(!checked.isEmpty()) {
            statusLabel.setText(checked.entrySet().stream().map(e -> "Checked with " + e.getKey() + " at " + TIME_FORMAT.format(e.getValue()) + ".")
                    .collect(java.util.stream.Collectors.joining(" "))
                    + (noRuneIndex && runes ? " This server does not index runes, so outputs without inscriptions count as unchecked (start ord with --index-runes)." : "")
                    + lagNotices.stream().map(notice -> " " + notice).collect(java.util.stream.Collectors.joining()));
        } else {
            statusLabel.setText("Checking outputs for " + collectibles + "...");
        }
        preferencesButton.setVisible(!off.isEmpty());

        inscriptionTiles.getChildren().clear();
        for(Map.Entry<String, Holding> entry : inscriptions.entrySet()) {
            inscriptionTiles.getChildren().add(tile(entry.getKey(), entry.getValue()));
        }
        List<RuneRow> rows = new ArrayList<>();
        for(Map.Entry<String, RuneBalance> rune : runeTotals.entrySet()) {
            rows.add(new RuneRow(rune.getKey(), rune.getValue().symbol(), rune.getValue().format(), runeOutputs.get(rune.getKey())));
        }
        runesTable.getItems().setAll(rows);
        runesTable.setPlaceholder(builtIn ? new Label(TOKEN_NOTICE) : null);

        boolean nothing = inscriptions.isEmpty() && rows.isEmpty() && off.isEmpty();
        emptyLabel.setVisible(nothing);
        emptyLabel.setText(coin != Coin.LITECOIN ? "Nothing found." : "Nothing found. If your inscriptions are in a Litescribe wallet, restore its seed here as two wallets: Taproot (P2TR) at m/86'/2'/0' " +
                "and Native Segwit (P2WPKH) at m/84'/2'/0'. Advanced: some Litescribe wallets use m/44'/2'/0' paths; set a custom derivation in the wallet Settings.");

        Holding selected = selectedId == null ? null : inscriptions.get(selectedId);
        showDetail(selected == null ? null : selectedId);
        if(selected == null) {
            selectedId = null;
        }
    }

    private Node tile(String id, Holding holding) {
        VBox tile = new VBox(4);
        tile.getStyleClass().add("inscription-tile");
        if(id.equals(selectedId)) {
            tile.getStyleClass().add("selected");
        }
        Label number = new Label(id.substring(0, 8) + "…");
        tile.getChildren().addAll(InscriptionPreview.placeholder("Loading", TILE_SIZE), number);
        tile.setUserData(holding);
        tile.setOnMouseClicked(event -> {
            selectedId = id;
            inscriptionTiles.getChildren().forEach(node -> node.getStyleClass().remove("selected"));
            tile.getStyleClass().add("selected");
            showDetail(id);
        });
        load(id, holding, loaded -> {
            tile.getChildren().set(0, preview(loaded, TILE_SIZE));
            if(loaded.inscription() != null) {
                number.setText(loaded.minted() != null ? loaded.minted() : "#" + loaded.inscription().number());
            }
        });
        return tile;
    }

    private void showDetail(String id) {
        detailPane.getChildren().clear();
        if(id == null) {
            detailPane.getChildren().add(new Label("Select an inscription to see its details."));
            return;
        }
        Holding holding = inscriptionTiles.getChildren().stream().map(Node::getUserData).filter(Holding.class::isInstance).map(Holding.class::cast)
                .filter(h -> h.output().inscriptions().contains(id)).findFirst().orElse(null);
        if(holding == null) {
            return;
        }
        load(id, holding, loaded -> {
            if(!id.equals(selectedId)) {
                return;
            }
            detailPane.getChildren().clear();
            detailPane.getChildren().add(preview(loaded, DETAIL_SIZE));
            OrdInscription inscription = loaded.inscription();
            addDetail("Inscription", id);
            if(inscription != null) {
                if(loaded.minted() != null) {
                    addDetail("Minted", loaded.minted());
                } else {
                    addDetail("Number", String.valueOf(inscription.number()));
                }
                addDetail("Content type", inscription.contentType() == null ? "None" : inscription.contentType());
                addDetail("Size", inscription.contentLength() < 0 ? "Unknown" : inscription.contentLength() + " bytes");
                if(inscription.satpoint() != null) {
                    addDetail("Sat offset", inscription.satpoint().substring(inscription.satpoint().lastIndexOf(':') + 1));
                }
            }
            addDetail("Output", holding.utxo().toString());
            addDetail("Wallet", holding.wallet().getFullDisplayName());
            if(loaded.error() != null) {
                addDetail("Note", loaded.error());
            }

            //Named by its host, so it is clear which site the browser is about to tell which inscription was looked at
            String page = OrdServer.explorerUrl(holding.serverUrl(), holding.serverUrl() != null && OrdClient.takesAccessKey(holding.serverUrl()),
                    holding.wallet().getCoin(), Network.get(), id);
            if(page != null) {
                Hyperlink explorer = new Hyperlink("Open on " + java.net.URI.create(page).getHost());
                explorer.setOnAction(event -> AppServices.get().getApplication().getHostServices().showDocument(page));
                detailPane.getChildren().add(explorer);
            }
            if((inscription != null && inscription.satpoint() != null) || holding.serverUrl() == null) {
                Button send = new Button("Send...");
                send.setOnAction(event -> sendFresh(send, id, holding));
                detailPane.getChildren().add(send);
            }
            if(holding.utxo().getStatus() == Status.PROTECTED) {
                Button release = new Button("Spend as plain " + holding.wallet().getCoin().getTicker() + "...");
                release.setOnAction(event -> ReleaseDialog.release(holding.wallet(), holding.utxo(), holding.output()));
                detailPane.getChildren().add(release);
            } else if(holding.utxo().getStatus() == Status.RELEASED) {
                detailPane.getChildren().add(new Label("Released: this output can be spent as plain " + holding.wallet().getCoin().getTicker() + "."));
            }
        });
    }

    private record Located(String satpoint, OrdOutput output) {
    }

    /**
     * Asks the server where the inscription is now and what else is on that output, then opens the send dialog, so a
     * cached detail or an older check never decides what the transaction sends or whether the output is split.
     */
    private static void sendFresh(Button send, String id, Holding holding) {
        javafx.stage.Window owner = send.getScene().getWindow();
        Wallet wallet = holding.wallet();
        if(holding.serverUrl() == null) {
            //Found by the built-in tracker: the coin's check says where the inscription sits in it
            com.sparrowwallet.drongo.wallet.InscriptionCheck check = check(holding);
            com.sparrowwallet.drongo.ordinals.track.Found found = check == null ? null : found(check, id);
            if(found == null || found.offset() < 0) {
                AppServices.showErrorDialog("Cannot send inscription", "Inscription offset unknown; use Check deeper");
                return;
            }
            CollectibleSendDialog.sendInscription(owner, wallet, id, holding.utxo() + ":" + found.offset(),
                    com.sparrowwallet.sparrow.wallet.collectibles.track.CheckPolicy.asAnswer(check, null, holding.utxo().getValue()));
            return;
        }
        javafx.concurrent.Task<Located> lookup = new javafx.concurrent.Task<>() {
            @Override
            protected Located call() throws Exception {
                Coin previous = Coin.beginScope(wallet.getCoin());
                try {
                    OrdClient client = OrdClient.forApp(holding.serverUrl());
                    String satpoint = client.inscription(id).satpoint();
                    int offsetAt = satpoint == null ? -1 : satpoint.lastIndexOf(':');
                    if(offsetAt <= 0) {
                        throw new java.io.IOException("The server did not say where the inscription is");
                    }
                    OrdOutput output = client.output(satpoint.substring(0, offsetAt));
                    if(output.spent()) {
                        throw new IllegalArgumentException("The inscription is not in an unspent output of this wallet");
                    }
                    return new Located(satpoint, output);
                } finally {
                    Coin.endScope(previous);
                }
            }
        };
        send.setDisable(true);
        lookup.setOnSucceeded(event -> {
            send.setDisable(false);
            CollectibleSendDialog.sendInscription(owner, wallet, id, lookup.getValue().satpoint(), lookup.getValue().output());
        });
        lookup.setOnFailed(event -> {
            send.setDisable(false);
            Throwable e = lookup.getException();
            String message = e.getMessage() == null ? e.toString() : e.getMessage();
            AppServices.showErrorDialog("Cannot send inscription", e instanceof IllegalArgumentException ? message : CollectibleSend.serverProblem(message));
        });
        Thread thread = new Thread(lookup, "Inscription location");
        thread.setDaemon(true);
        thread.start();
    }

    private void addDetail(String name, String value) {
        Label nameLabel = new Label(name);
        nameLabel.getStyleClass().add("detail-name");
        Label valueLabel = new Label(value);
        valueLabel.setWrapText(true);
        detailPane.getChildren().addAll(nameLabel, valueLabel);
    }

    private static Node preview(Details loaded, double size) {
        if(loaded.content() == null) {
            return InscriptionPreview.placeholder(loaded.error() != null ? loaded.error()
                    : (loaded.inscription() != null && loaded.inscription().contentType() != null ? loaded.inscription().contentType() : "No preview"), size);
        }
        String key = loaded.inscription() == null ? null : loaded.inscription().id();
        return InscriptionPreview.node(key, loaded.inscription() == null ? null : loaded.inscription().contentType(), loaded.content(), size);
    }

    /** Details and content for an inscription, from the cache or fetched in the background, handed back on the FX thread. */
    private static com.sparrowwallet.drongo.wallet.InscriptionCheck check(Holding holding) {
        Wallet master = holding.wallet().isNested() ? holding.wallet().getMasterWallet() : holding.wallet();
        CollectiblesManager.Snapshot snapshot = CollectiblesManager.get().getSnapshot(master);
        return snapshot == null ? null : snapshot.checks().get(holding.utxo().toString());
    }

    private static com.sparrowwallet.drongo.ordinals.track.Found found(com.sparrowwallet.drongo.wallet.InscriptionCheck check, String id) {
        return check.found().stream().filter(f -> f.inscriptionId().equals(id)).findFirst().orElse(null);
    }

    /** Details for an inscription the built-in tracker found: content read from its transactions over the coin's server. */
    private static void loadFromChain(String id, Holding holding, java.util.function.Consumer<Details> consumer) {
        Coin coin = holding.wallet().getCoin();
        com.sparrowwallet.drongo.wallet.InscriptionCheck check = check(holding);
        com.sparrowwallet.drongo.ordinals.track.Found found = check == null ? null : found(check, id);
        Map<com.sparrowwallet.drongo.protocol.Sha256Hash, com.sparrowwallet.drongo.wallet.BlockTransaction> walletTxs = new HashMap<>(holding.wallet().getWalletTransactions());
        fetcher.submit(() -> {
            Details loaded;
            Coin previous = Coin.beginScope(coin);
            try {
                String minted = found == null ? null : found.mintHeight() > 0 ? mintedLabel(found.mintHeight(), found.mintTime()) : "Minted, not yet confirmed";
                String satpoint = found == null || found.offset() < 0 ? null : holding.utxo() + ":" + found.offset();
                if(!com.sparrowwallet.sparrow.net.ElectrumServer.isConnectedTo(coin)) {
                    loaded = new Details(new OrdInscription(id, -1, null, -1, satpoint, holding.utxo().getValue()), null,
                            "Connect to the " + coin.getCapitalizedName() + " server to load it", minted);
                } else {
                    com.sparrowwallet.drongo.ordinals.track.InscriptionContent content = com.sparrowwallet.drongo.ordinals.track.InscriptionContent.fromChain(id,
                            found == null ? null : found.mintTxid(),
                            com.sparrowwallet.sparrow.wallet.collectibles.track.ServerChainSource.of(walletTxs, new com.sparrowwallet.sparrow.net.ElectrumServer()));
                    OrdInscription inscription = new OrdInscription(id, -1, content == null ? null : content.contentType(), content == null ? -1 : content.body().length,
                            satpoint, holding.utxo().getValue());
                    if(content == null) {
                        loaded = new Details(inscription, null, "Could not read it from the chain", minted);
                    } else if(content.body().length > OrdClient.MAX_CONTENT_BYTES) {
                        loaded = new Details(inscription, null, "Too large to preview", minted);
                    } else {
                        loaded = new Details(inscription, content.body(), null, minted);
                        details.put("chain|" + id, loaded);
                    }
                }
            } catch(Exception e) {
                loaded = new Details(null, null, "Could not load: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
            } finally {
                Coin.endScope(previous);
            }
            Details result = loaded;
            Platform.runLater(() -> consumer.accept(result));
        });
    }

    private static void load(String id, Holding holding, java.util.function.Consumer<Details> consumer) {
        if(holding.serverUrl() == null) {
            Details cached = details.get("chain|" + id);
            if(cached != null) {
                consumer.accept(cached);
            } else {
                loadFromChain(id, holding, consumer);
            }
            return;
        }
        String key = holding.serverUrl() + "|" + id;
        Details cached = details.get(key);
        if(cached != null) {
            consumer.accept(cached);
            return;
        }
        Coin coin = holding.wallet().getCoin();
        fetcher.submit(() -> {
            Details loaded;
            Coin previous = Coin.beginScope(coin);
            try {
                OrdClient client = OrdClient.forApp(holding.serverUrl());
                OrdInscription inscription = client.inscription(id);
                if(inscription.contentLength() > OrdClient.MAX_CONTENT_BYTES) {
                    loaded = new Details(inscription, null, "Too large to preview");
                } else {
                    byte[] content;
                    try {
                        content = client.content(id);
                    } catch(OrdClient.ContentTooLargeException e) {
                        content = null;
                    }
                    loaded = new Details(inscription, content, content == null ? "Too large to preview" : null);
                }
                details.put(key, loaded);
            } catch(Exception e) {
                loaded = new Details(null, null, "Could not load: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
            } finally {
                Coin.endScope(previous);
            }
            Details result = loaded;
            Platform.runLater(() -> consumer.accept(result));
        });
    }
}
