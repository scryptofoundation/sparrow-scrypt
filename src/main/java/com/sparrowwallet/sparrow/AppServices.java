package com.sparrowwallet.sparrow;

import com.google.common.eventbus.Subscribe;
import com.google.common.net.HostAndPort;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.OsType;
import com.sparrowwallet.drongo.SecureString;
import com.sparrowwallet.drongo.address.Address;
import com.sparrowwallet.drongo.bip47.PaymentCode;
import com.sparrowwallet.drongo.crypto.ECKey;
import com.sparrowwallet.drongo.crypto.EncryptionType;
import com.sparrowwallet.drongo.crypto.InvalidPasswordException;
import com.sparrowwallet.drongo.crypto.Key;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.wallet.*;
import com.sparrowwallet.sparrow.control.DialogImage;
import com.sparrowwallet.sparrow.control.WalletPasswordDialog;
import com.sparrowwallet.sparrow.glyphfont.FontAwesome5;
import com.sparrowwallet.sparrow.net.Auth47;
import com.sparrowwallet.drongo.protocol.BlockHeader;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.protocol.Transaction;
import com.sparrowwallet.drongo.psbt.PSBT;
import com.sparrowwallet.drongo.silentpayments.InvalidSilentPaymentException;
import com.sparrowwallet.drongo.uri.BitcoinURI;
import com.sparrowwallet.sparrow.control.TrayManager;
import com.sparrowwallet.sparrow.event.*;
import com.sparrowwallet.sparrow.io.*;
import com.sparrowwallet.sparrow.io.db.DbPersistence;
import com.sparrowwallet.sparrow.wallet.PasswordNotChangedException;
import com.sparrowwallet.sparrow.wallet.SettingsWalletForm;
import com.sparrowwallet.sparrow.net.*;
import com.sparrowwallet.sparrow.wallet.SameSeedChildWallets;
import io.reactivex.rxjavafx.schedulers.JavaFxScheduler;
import io.reactivex.subjects.PublishSubject;
import javafx.application.Application;
import javafx.application.ColorScheme;
import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.concurrent.ScheduledService;
import javafx.concurrent.Service;
import javafx.concurrent.Task;
import javafx.event.EventHandler;
import javafx.concurrent.Worker;
import javafx.fxml.FXMLLoader;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.TraversalDirection;
import javafx.scene.control.*;
import javafx.scene.control.Dialog;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.text.Font;
import javafx.stage.FileChooser;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Callback;
import javafx.util.Duration;
import org.controlsfx.glyphfont.Glyph;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.*;
import java.awt.desktop.OpenFilesHandler;
import java.awt.desktop.OpenURIHandler;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.net.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.sparrowwallet.sparrow.AppController.CONNECTION_FAILED_PREFIX;
import static com.sparrowwallet.sparrow.control.DownloadVerifierDialog.*;

public class AppServices {
    private static final Logger log = LoggerFactory.getLogger(AppServices.class);

    private static final int SERVER_PING_PERIOD_SECS = 60;
    private static final int PUBLIC_SERVER_RETRY_PERIOD_SECS = 3;
    private static final int PRIVATE_SERVER_RETRY_PERIOD_SECS = 15;
    public static final int ENUMERATE_HW_PERIOD_SECS = 30;
    private static final int RATES_PERIOD_SECS = 5 * 60;
    private static final int VERSION_CHECK_PERIOD_HOURS = 24;
    private static final int CONNECTION_DELAY_SECS = 2;
    private static final int RATES_DELAY_SECS_DEFAULT = 2;
    private static final int RATES_DELAY_SECS_WINDOWS = 5;
    private static final Currency DEFAULT_FIAT_CURRENCY = Currency.getInstance("USD");
    private static final String TOR_DEFAULT_PROXY_CIRCUIT_ID = "default";

    public static final List<Integer> TARGET_BLOCKS_RANGE = List.of(1, 2, 3, 4, 5, 10, 25, 50);
    private static final List<Double> LONG_FEE_RATES_RANGE = List.of(1d, 2d, 4d, 8d, 16d, 32d, 64d, 128d, 256d, 512d, 1024d, 2048d, 4096d, 8192d);
    //The merge-mined Scrypto chains (Dogecoin et al.) denominate fees in the same 1e-8 unit as Bitcoin but at
    //roughly 1000x the nominal rate - server estimatefee routinely returns tens of thousands of sat/vB - so
    //their fee slider range extends far higher (up to 2^17) than Litecoin's Bitcoin-scale range. Without this
    //the estimated rate falls off the top of the slider and the send fee cannot be positioned or calculated.
    private static final List<Double> HIGH_FEE_RATES_RANGE = List.of(1d, 2d, 4d, 8d, 16d, 32d, 64d, 128d, 256d, 512d, 1024d, 2048d, 4096d, 8192d, 16384d, 32768d, 65536d, 131072d);
    private static final EventHandler<javafx.scene.input.KeyEvent> FORWARD_UNUSED_ESCAPE = event -> {
        if(event.getCode() == KeyCode.ESCAPE && event.getTarget() instanceof Node node && node.getParent() != null && isEscapeUnused(node)) {
            event.consume();
            node.getParent().fireEvent(event);
        }
    };
    private static final ChangeListener<Boolean> NOT_FOCUS_TRAVERSABLE = (observable, wasTraversable, traversable) -> {
        if(traversable) {
            ((Node)((ReadOnlyProperty<?>)observable).getBean()).setFocusTraversable(false);
        }
    };

    private static AppServices INSTANCE;

    private final InteractionServices interactionServices;

    private static HttpClientService httpClientService;

    private final Application application;

    private final Map<Window, List<WalletTabData>> walletWindows = new LinkedHashMap<>();

    //The open wallet tabs of every window, as they stood at the last change. Replaced whole on the application thread, so it can be read
    //from any thread: the connections of the coins with an open wallet are matched to it
    private volatile List<WalletTabData> openWalletTabs = List.of();

    private TrayManager trayManager;

    private final PublishSubject<NewBlockEvent> newBlockSubject = PublishSubject.create();

    private static Image windowIcon;

    //The one switch the user sees, for every coin: set by the server toggle, and set once a connection succeeds. A connection that fails turns
    //it off only where nothing else is connected and the coin does not keep a connection of its own (ConnectionPolicy.turnsOnlineOff), which
    //with a connection per coin is never: the coin that failed goes on retrying and the switch stays as the user set it. What
    //the user asked for is isOnlineWanted(), and what each coin's connection is doing is in connectionStates below, which is what code acting
    //for a wallet or a connection event asks (isConnected(coin)). This and the no argument isConnected() are for the interface as a whole
    private static final BooleanProperty onlineProperty = new SimpleBooleanProperty(false);

    private static final CoinConnectionStates connectionStates = new CoinConnectionStates();

    private ExchangeSource.RatesService ratesService;

    //The connection service of each coin that is to be connected, by coin: one for every coin that keeps its own connection and has an open
    //wallet, and one for the coin in front. A service connects for its own coin only and closes only that coin's connection. Changed on the
    //application thread alone, by syncConnections() and what it calls
    private final Map<com.sparrowwallet.drongo.Coin, ElectrumServer.ConnectionService> connectionServices = new ConcurrentHashMap<>();

    //The header sync of each connection, which lives as long as its connection service
    private final Map<com.sparrowwallet.drongo.Coin, ElectrumServer.HeaderSyncService> headerSyncServices = new ConcurrentHashMap<>();

    //The latest once-off fetch of fee rates for each coin, so that one coin's fetch in flight does not hold back another's
    private final Map<com.sparrowwallet.drongo.Coin, ElectrumServer.FeeRatesService> feeRatesServices = new ConcurrentHashMap<>();

    //The failures in a row of each coin whose one public server is being tried again, by which the wait before its next attempt grows
    private final SingleServerRetries singleServerRetries = new SingleServerRetries();

    //The coins whose connection is made over the app's own Tor and has not been started because Tor is not running yet
    private final Set<com.sparrowwallet.drongo.Coin> awaitingTor = EnumSet.noneOf(com.sparrowwallet.drongo.Coin.class);

    //Whether start() has made the services. Until then there is nothing to connect: tabs opening at startup change the coin in front and
    //the open wallets, and start() connects for what is open and in front by then
    private boolean started;

    private Hwi.ScheduledEnumerateService deviceEnumerateService;

    private VersionCheckService versionCheckService;

    private TorService torService;

    private ScheduledService<Void> preventSleepService;

    //The announced tip, the minimum relay fee rates and the mempool histogram of each coin's chain. A height or a fee rate of one chain is
    //never used for a wallet of another: Dogecoin's tip is in the millions where Luckycoin's signature rule turns on a height of 276500
    private static final CoinChainState chainState = new CoinChainState();

    private static volatile boolean systemDarkTheme;

    private static final CoinBlockSummaries blockSummaries = new CoinBlockSummaries();

    //Keyed per coin for the same reason the exchange rates below are: these chains do not share a fee
    //scale, and ElectrumServer.getFeeEstimates seeds a new connection from this cache, so a single map
    //hands the newly focused coin whatever the previous one was paying - Litecoin's 1 sat/vB to a chain
    //that will not relay under 100, or Dogecoin's thousands to Litecoin.
    private static final Map<com.sparrowwallet.drongo.Coin, Map<Integer, Double>> targetBlockFeeRates = new ConcurrentHashMap<>();


    //The minimum relay fee rate the configuration held at startup, which is not a coin's: it stands in for every coin whose server has
    //not set one, as it did when there was one rate
    private static Double configuredMinimumRelayFeeRate;

    //Rates are cached per coin - one app holds wallets of several coins, and applying one coin's rate to
    //another's balance shows a wildly wrong fiat value (e.g. a Dogecoin balance at the Litecoin price)
    private static final Map<com.sparrowwallet.drongo.Coin, CurrencyRate> fiatCurrencyExchangeRates = new ConcurrentHashMap<>();

    private static List<Device> devices;

    private static final List<File> argFiles = new ArrayList<>();

    private static final List<URI> argUris = new ArrayList<>();

    private static final Map<Sha256Hash, BitcoinURI> payjoinURIs = new HashMap<>();

    private final ChangeListener<Boolean> onlineServicesListener = new ChangeListener<>() {
        @Override
        public void changed(ObservableValue<? extends Boolean> observable, Boolean oldValue, Boolean online) {
            if(online) {
                //Starts Tor first where it is needed: each coin's connection waits for it on its own
                restartServices();
            } else {
                connectionStates.offline();
                cancelConnections();
                ratesService.cancel();
                versionCheckService.cancel();

                if(httpClientService != null) {
                    HttpClientService.ShutdownService shutdownService = new HttpClientService.ShutdownService(httpClientService);
                    shutdownService.start();
                }
            }
        }
    };

    private static final OpenURIHandler openURIHandler = event -> {
        openURI(event.getURI());
    };

    private static final OpenFilesHandler openFilesHandler = event -> {
        openFiles(event.getFiles(), null);
    };

    private AppServices(Application application, InteractionServices interactionServices) {
        this.application = application;
        this.interactionServices = interactionServices;

        newBlockSubject.buffer(4, TimeUnit.SECONDS)
                .filter(newBlockEvents -> !newBlockEvents.isEmpty())
                .observeOn(JavaFxScheduler.platform())
                .subscribe(this::fetchBlockSummaries, exception -> log.error("Error fetching block summaries", exception));

        EventManager.get().register(this);
        EventManager.get().register(com.sparrowwallet.sparrow.wallet.collectibles.CollectiblesManager.get());
    }

    public void start() {
        Config config = Config.get();
        ratesService = createRatesService(config.getExchangeSource(), config.getFiatCurrency());
        versionCheckService = createVersionCheckService();
        torService = createTorService();
        preventSleepService = createPreventSleepService();

        onlineProperty.addListener(onlineServicesListener);
        configuredMinimumRelayFeeRate = getConfiguredMinimumRelayFeeRate(config);
        //A web server that limits requests is left alone for as long as it asks, and a wallet loading from it stands still for that long.
        //Said only of the server of the coin in front: a coin in the background reads its wallets all the same, and nobody is waiting on it
        com.sparrowwallet.sparrow.net.esplora.HostRequestLimiter.setPauseListener((host, millis) -> Platform.runLater(() -> {
            Server focusedServer = Config.get().getServer();
            if(focusedServer != null && isServerHost(focusedServer.getUrl(), host)) {
                EventManager.get().post(new StatusEvent(limitedServerStatus(host, millis), limitedServerStatusSecs(millis)));
            }
        }));
        started = true;

        if(config.getMode() == Mode.ONLINE) {
            //Makes and starts the connection of each coin that is to be connected, and starts Tor first where it is needed
            restartServices();
        } else {
            //Offline from the start: no connection was made, so there is no coin to name
            EventManager.get().post(new DisconnectionEvent(null));
        }

        addURIHandlers();
    }

    /** What the status bar says while a web server that limits requests is left alone, so that a load waiting on it does not look hung. */
    static String limitedServerStatus(String host, long millis) {
        long secs = Math.max(1, Math.round(millis / 1000d));
        return host + " is limiting requests, waiting " + secs + (secs == 1 ? " second" : " seconds") + " before asking again";
    }

    /** Whether the server at the given URL is the given host, as the request limiter names hosts: the host, and the port where one is given. */
    static boolean isServerHost(String serverUrl, String host) {
        return serverUrl != null && host != null && host.equals(com.sparrowwallet.sparrow.net.esplora.HostRequestLimiter.hostKey(serverUrl));
    }

    //Shown for as long as the wait lasts, and no shorter than any other status
    static int limitedServerStatusSecs(long millis) {
        return (int)Math.max(StatusEvent.DEFAULT_SHOW_DURATION_SECS, Math.min(Math.round(millis / 1000d), 120));
    }

    private void restartServices() {
        Config config = Config.get();
        //Asked for outright (on going online, at startup, once Tor is running), so a connection that had stopped after a failure is tried again
        boolean torNeeded = syncConnections(true, null);

        //The other services go through the proxy of the coin in front, and wait for Tor where that coin needs it, as they did. They are
        //started from here again once Tor is running
        if((torNeeded || isWaitingForTor()) && !isTorRunning()) {
            startTorService();
        }

        if(isWaitingForTor()) {
            return;
        }

        if(config.isFetchRates()) {
            restartService(ratesService);
        }

        if(config.isCheckNewVersions() && Network.get() == Network.MAINNET && Interface.get() == Interface.DESKTOP) {
            restartService(versionCheckService);
        }

        if(config.isPreventSleep()) {
            restartService(preventSleepService);
        }
    }

    /**
     * The coins that are to be connected while the app is online: those that keep their own connection and have an open wallet, and the coin
     * in front.
     */
    private Set<com.sparrowwallet.drongo.Coin> wantedCoins() {
        List<com.sparrowwallet.drongo.Coin> openWalletCoins = new ArrayList<>();
        for(WalletTabData walletTabData : openWalletTabs) {
            Wallet wallet = walletTabData.getWallet();
            if(wallet != null && wallet.getCoin() != null) {
                openWalletCoins.add(wallet.getCoin());
            }
        }

        return ConnectionPolicy.wantedCoins(openWalletCoins, com.sparrowwallet.drongo.Coin.getGlobal(), Config.get().isConnectionPerCoin());
    }

    /** Whether the given coin keeps a connection of its own while it has an open wallet, whatever coin is in front. */
    public static boolean keepsOwnConnection(com.sparrowwallet.drongo.Coin coin) {
        return ConnectionPolicy.keepsOwnConnection(coin, Config.get().isConnectionPerCoin());
    }

    //Whether the given coin's connection is made over the app's own Tor, which then has to be running before it is started
    private static boolean needsInternalTor(com.sparrowwallet.drongo.Coin coin) {
        return forCoin(coin, () -> ConnectionPolicy.needsInternalTor(Config.get().isUseProxy(), Config.get().requiresTor(),
                CoinConnections.isFallenBackToTor(coin, Config.get().getProxyServer())));
    }

    /**
     * Matches the connections to the open wallets and the coin in front, where the app means to be connected: the service of a coin that is
     * no longer to be connected is retired, and one is made and started for each coin that is and has none running. A service that is
     * running, or waiting to retry, is left exactly as it is, so that a change of tab or of the open wallets restarts nothing. Returns
     * whether a coin was left unstarted because Tor is not running yet, for the caller to start Tor.
     *
     * @param retryFailed whether a service that stopped after a failure it does not retry is started again
     * @param retryCoin a coin whose stopped service is started again in any case, or null
     */
    private boolean syncConnections(boolean retryFailed, com.sparrowwallet.drongo.Coin retryCoin) {
        if(!started || !ConnectionPolicy.connectionsWanted(onlineProperty.get(), Config.get().getMode())) {
            return false;
        }

        Set<com.sparrowwallet.drongo.Coin> wanted = wantedCoins();
        for(com.sparrowwallet.drongo.Coin coin : List.copyOf(connectionServices.keySet())) {
            if(!wanted.contains(coin)) {
                retireConnection(coin);
            }
        }

        boolean torNeeded = false;
        for(com.sparrowwallet.drongo.Coin coin : wanted) {
            ElectrumServer.ConnectionService service = connectionServices.get(coin);
            if(!forCoin(coin, () -> Config.get().hasServer())) {
                //No server is configured for the coin, so nothing is tried for it
                if(service != null && service.isRunning()) {
                    service.cancel();
                }
                continue;
            }

            if(service == null) {
                service = createConnectionService(coin);
                connectionServices.put(coin, service);
            }

            if(!ConnectionPolicy.startsOnSync(service.getState(), retryFailed || coin == retryCoin)) {
                continue;
            }

            if(needsInternalTor(coin) && !isTorRunning()) {
                //Started once Tor is running. The coins that do not need Tor are not kept waiting for it
                awaitingTor.add(coin);
                torNeeded = true;
                continue;
            }

            restartService(service);
        }

        return torNeeded;
    }

    //For a change of tab or of the open wallets, by which nobody asked for a reconnection: Tor is started where a coin now needs it, without
    //resetting the retries of one that is already starting or waiting to
    private void matchConnections(com.sparrowwallet.drongo.Coin retryCoin) {
        if(syncConnections(false, retryCoin) && torService != null && !isTorRunning()
                && torService.getState() != Worker.State.SCHEDULED && torService.getState() != Worker.State.RUNNING) {
            startTorService();
        }
    }

    //The coin is no longer to be connected: its last wallet has closed, or with the setting off it has left the front.
    //Its connection is closed and forgotten, and the connections of the other coins are not touched
    private void retireConnection(com.sparrowwallet.drongo.Coin coin) {
        ElectrumServer.ConnectionService service = connectionServices.remove(coin);
        if(service != null) {
            service.retire();
            EventManager.get().unregister(service);
        }

        ElectrumServer.HeaderSyncService headerSyncService = headerSyncServices.remove(coin);
        if(headerSyncService != null) {
            headerSyncService.cancel();
            EventManager.get().unregister(headerSyncService);
        }

        feeRatesServices.remove(coin);
        awaitingTor.remove(coin);
        singleServerRetries.retired(coin);
        //Nothing is connected or being tried for the coin any longer, so a failure to reach its server is no longer being retried
        connectionStates.abandoned(coin);
    }

    //Closes every coin's connection, for going offline. The services are kept, with what was learned from their servers, for going online again
    private void cancelConnections() {
        awaitingTor.clear();
        for(ElectrumServer.ConnectionService service : connectionServices.values()) {
            service.cancel();
        }
    }

    //Restarts a connection service from a deferred call, unless its coin has been retired or given another service since
    private void restartConnection(ElectrumServer.ConnectionService service) {
        if(service.getCoin() != null && connectionServices.get(service.getCoin()) == service) {
            restartService(service);
        }
    }

    private boolean isAnotherCoinConnected(com.sparrowwallet.drongo.Coin coin) {
        for(com.sparrowwallet.drongo.Coin other : connectionServices.keySet()) {
            if(other != coin && connectionStates.isConnected(other)) {
                return true;
            }
        }

        return false;
    }

    private void startTorService() {
        if(torService.getState() == Worker.State.SCHEDULED) {
            torService.cancel();
            torService.reset();
        }

        if(torService.getState() != Worker.State.RUNNING) {
            torService.start();
        }
    }

    private void restartService(ScheduledService<?> service) {
        //Before start() has made the services there is nothing to restart
        if(service == null) {
            return;
        }

        if(service.isRunning()) {
            service.cancel();
        }

        if(service.getState() == Worker.State.CANCELLED || service.getState() == Worker.State.FAILED) {
            service.reset();
        }

        if(!service.isRunning()) {
            service.start();
        }
    }

    public void stop() {
        cancelConnections();

        if(ratesService != null) {
            ratesService.cancel();
        }

        if(versionCheckService != null) {
            versionCheckService.cancel();
        }

        if(httpClientService != null) {
            HttpClientService.ShutdownService shutdownService = new HttpClientService.ShutdownService(httpClientService);
            shutdownService.start();
        }

        if(Tor.getDefault() != null) {
            Tor.getDefault().close();
        }
    }

    //The connection service of one coin, with the header sync that follows its tip. It connects for that coin whatever coin is in front,
    //retries on its own schedule, and what it does on failing is done for its coin alone
    private ElectrumServer.ConnectionService createConnectionService(com.sparrowwallet.drongo.Coin coin) {
        ElectrumServer.ConnectionService connectionService = new ElectrumServer.ConnectionService(coin);
        //Delay startup on first connection to Bitcoin Core to allow any unencrypted wallets to open first
        connectionService.setDelay(getServerType(coin) == ServerType.BITCOIN_CORE ? Duration.seconds(CONNECTION_DELAY_SECS) : Duration.ZERO);
        connectionService.setPeriod(Duration.seconds(SERVER_PING_PERIOD_SECS));
        connectionService.setRestartOnFailure(true);
        //The service adds to the period after each failure, by its own rule. That is kept, except while the coin's one public server is
        //being tried again: the wait is then the period set for that failure, no more and no less
        Callback<ScheduledService<?>, Duration> serviceBackoff = connectionService.getBackoffStrategy();
        connectionService.setBackoffStrategy(service -> singleServerRetries.isRetrying(coin) || serviceBackoff == null ? service.getPeriod() : serviceBackoff.call(service));
        EventManager.get().register(connectionService);
        registerHeaderSyncService(coin);

        connectionService.setOnRunning(workerStateEvent -> {
            connectionService.setDelay(Duration.ZERO);
            //Asked of the coin this attempt is for, and its server named: the focus may have moved since the attempt was started
            com.sparrowwallet.drongo.Coin startCoin = connectionService.getCoin();
            if(!ElectrumServer.isConnectedTo(startCoin)) {
                EventManager.get().post(new ConnectionStartEvent(getServerDisplayName(startCoin), startCoin));
            }
        });
        connectionService.setOnSucceeded(successEvent -> {
            connectionService.setPeriod(Duration.seconds(SERVER_PING_PERIOD_SECS));
            connectionService.setRestartOnFailure(true);

            onlineProperty.removeListener(onlineServicesListener);
            onlineProperty.setValue(true);
            onlineProperty.addListener(onlineServicesListener);

            FeeRatesUpdatedEvent event = connectionService.getValue();
            if(event instanceof ConnectionEvent connectionEvent) {
                //Before the event is posted: a wallet form refreshes on it where its coin is connected, and may be told before this class is
                connectionStates.connected(getEventCoin(connectionEvent.getCoin()));
                singleServerRetries.connected(coin);
            } else {
                //A ping, a period after the connection was made or last answered: the server is there, and its next failure is the first
                singleServerRetries.reset(coin);
            }
            if(event != null) {
                EventManager.get().post(event);
            }
        });
        connectionService.setOnFailed(failEvent -> {
            //Everything below is done for the coin whose connection failed, not for the coin in front: its settings are read under its scope,
            //one read at a time, and it is its server that is changed
            com.sparrowwallet.drongo.Coin failedCoin = connectionService.getCoin();

            //Close connection here to create a new transport next time we try
            connectionService.closeConnection();

            if(failEvent.getSource().getException() instanceof ServerConfigException) {
                connectionService.setRestartOnFailure(false);
            }

            if(failEvent.getSource().getException() instanceof TlsServerException tlsServerException && failEvent.getSource().getException().getCause() != null) {
                connectionService.setRestartOnFailure(false);
                if(tlsServerException.isCertificatePathFailure()) {
                    File crtFile = forCoin(failedCoin, () -> Config.get().getElectrumServerCert());
                    if(crtFile != null && getServerType(failedCoin) == ServerType.ELECTRUM_SERVER) {
                        AppServices.showErrorDialog("SSL Handshake Failed", "The configured server certificate at " + crtFile.getAbsolutePath() + " did not match the certificate provided by the server at " + tlsServerException.getServer().getHost() + "." +
                                "\n\nThis may be simply due to a certificate renewal, or it may indicate a man-in-the-middle attack." +
                                "\n\nChange the configured server certificate if you would like to proceed.");
                    } else {
                        crtFile = Storage.getCertificateFile(tlsServerException.getServer().getHost());
                        if(crtFile == null) {
                            crtFile = Storage.getCaCertificateFile(tlsServerException.getServer().getHost());
                        }
                        if(crtFile != null) {
                            Date expiredAt = TcpOverTlsTransport.getExpiredAt(crtFile);
                            String problem = expiredAt != null ? "The saved certificate for the server at " + tlsServerException.getServer().getHost() + " expired at " + expiredAt + ", and the certificate the server provided could not be verified."
                                    : "The certificate provided by the server at " + tlsServerException.getServer().getHost() + " appears to have changed.";
                            Optional<ButtonType> optButton = AppServices.showErrorDialog("SSL Handshake Failed", problem +
                                    "\n\nThis may be simply due to a certificate renewal, or it may indicate a man-in-the-middle attack." +
                                    "\n\nDo you still want to proceed?", ButtonType.NO, ButtonType.YES);
                            if(optButton.isPresent() && optButton.get() == ButtonType.YES) {
                                if(crtFile.delete()) {
                                    Platform.runLater(() -> restartConnection(connectionService));
                                    return;
                                } else {
                                    AppServices.showErrorDialog("Could not delete certificate", "The certificate file at " + crtFile.getAbsolutePath() + " could not be deleted.\n\nPlease delete this file manually.");
                                }
                            }
                        }
                    }
                } else if(tlsServerException.getCause().getCause() instanceof UnknownCertificateExpiredException expiredException) {
                    Optional<ButtonType> optButton = AppServices.showErrorDialog("SSL Handshake Failed", "The certificate provided by the server at " + tlsServerException.getServer().getHost() + " has expired. "
                            + tlsServerException.getMessage() + "." +
                            "\n\nDo you still want to proceed?", ButtonType.NO, ButtonType.YES);
                    if(optButton.isPresent() && optButton.get() == ButtonType.YES) {
                        Storage.saveCertificate(tlsServerException.getServer().getHost(), expiredException.getCertificate());
                        Platform.runLater(() -> restartConnection(connectionService));
                        return;
                    }
                }
            }

            //Not where this coin has left the proxy already: what failed then was not the proxy, and falling back again would retry without end
            String proxyServer = Config.get().getProxyServer();
            boolean proxyInUse = Config.get().isUseProxy() && proxyServer != null && !CoinConnections.isFallenBackToTor(failedCoin, proxyServer);
            if(fallsBackToTor(failEvent.getSource().getException() instanceof ProxyServerException, proxyInUse, Config.get().isAutoSwitchProxy(),
                    forCoin(failedCoin, () -> Config.get().requiresTor()))) {
                //Only this coin's connection leaves the proxy, and only for this session. The proxy setting is shared by every coin and by
                //the other services, so it is left as the user set it
                CoinConnections.fallBackToTor(failedCoin, proxyServer);
                if(isTorRunning()) {
                    Platform.runLater(() -> restartConnection(connectionService));
                } else {
                    //This coin's connection is started again once Tor is running, and no other coin's is restarted for it
                    awaitingTor.add(failedCoin);
                    Platform.runLater(() -> restartService(torService));
                }
                return;
            }

            //The failure is this coin's. The switch for the whole app is turned off by it only as it was while the app had one connection:
            //where the coin has no connection of its own to go on retrying, and no other coin is connected
            if(ConnectionPolicy.turnsOnlineOff(keepsOwnConnection(failedCoin), isAnotherCoinConnected(failedCoin))) {
                onlineProperty.removeListener(onlineServicesListener);
                onlineProperty.setValue(false);
                onlineProperty.addListener(onlineServicesListener);
            }

            log.debug("Connection failed", failEvent.getSource().getException());
            if(getServerType(failedCoin) == ServerType.PUBLIC_ELECTRUM_SERVER) {
                boolean changed = changePublicServer(failedCoin);
                if(changed) {
                    //Another public server, tried at once
                    singleServerRetries.reset(failedCoin);
                    connectionService.setPeriod(Duration.seconds(PUBLIC_SERVER_RETRY_PERIOD_SECS));
                } else {
                    //The coin's one public server, tried again after a wait that grows with each failure in a row
                    connectionService.setPeriod(Duration.seconds(singleServerRetries.connectionFailed(failedCoin)));
                }
                EventManager.get().post(new ConnectionFailedEvent(failEvent.getSource().getException(), failedCoin));
                if(!changed) {
                    Platform.runLater(() -> EventManager.get().post(new StatusEvent(CONNECTION_FAILED_PREFIX + "No public servers available that can serve the open wallets, retrying later...")));
                }
            } else {
                singleServerRetries.reset(failedCoin);
                connectionService.setPeriod(Duration.seconds(PRIVATE_SERVER_RETRY_PERIOD_SECS));
                EventManager.get().post(new ConnectionFailedEvent(failEvent.getSource().getException(), failedCoin));
            }
        });

        return connectionService;
    }

    /**
     * Whether a failed connection is tried again over the app's own Tor in place of the proxy: where it was the proxy that failed, the user
     * lets the app switch, and the server of the coin that failed is an onion address, which Tor can reach without the proxy.
     */
    static boolean fallsBackToTor(boolean proxyFailure, boolean useProxy, boolean autoSwitchProxy, boolean coinRequiresTor) {
        return proxyFailure && useProxy && autoSwitchProxy && coinRequiresTor;
    }

    private ElectrumServer.FeeRatesService createFeeRatesService(com.sparrowwallet.drongo.Coin coin) {
        ElectrumServer.FeeRatesService feeRatesService = new ElectrumServer.FeeRatesService(coin);
        feeRatesService.setOnSucceeded(workerStateEvent -> {
            EventManager.get().post(feeRatesService.getValue());
        });

        return feeRatesService;
    }

    /**
     * The header sync service is driven entirely by the events it subscribes to - started by an announced tip, cancelled on disconnection - so nothing
     * here restarts it. It is registered with the event bus for as long as its coin has a connection service, and held so that it can be
     * unregistered when that coin is no longer connected.
     */
    private void registerHeaderSyncService(com.sparrowwallet.drongo.Coin coin) {
        //One for each connection, acting on the tips of its own coin alone: the tip of one chain must not restart the sync of another
        ElectrumServer.HeaderSyncService headerSyncService = new ElectrumServer.HeaderSyncService(coin);
        headerSyncServices.put(coin, headerSyncService);
        headerSyncService.setPeriod(Duration.seconds(ElectrumServer.HeaderSyncService.RETRY_PERIOD_SECS));
        headerSyncService.setRestartOnFailure(true);
        EventManager.get().register(headerSyncService);

        //The service is started by the tip it is told about, so a successful run has nothing left to do until the next one
        headerSyncService.setOnSucceeded(successEvent -> {
            headerSyncService.cancel();
        });
        headerSyncService.setOnFailed(failEvent -> {
            log.warn("Failed to sync block headers, retrying in " + ElectrumServer.HeaderSyncService.RETRY_PERIOD_SECS + "s", failEvent.getSource().getException());
        });
    }

    private ExchangeSource.RatesService createRatesService(ExchangeSource exchangeSource, Currency currency) {
        ExchangeSource.RatesService ratesService = new ExchangeSource.RatesService(
                exchangeSource == null ? ExchangeSource.getDefault() : exchangeSource,
                currency == null ? DEFAULT_FIAT_CURRENCY : currency);
        //Delay startup on first run, Windows requires a longer delay
        ratesService.setDelay(OsType.getCurrent() == OsType.WINDOWS ? Duration.seconds(RATES_DELAY_SECS_WINDOWS) : Duration.seconds(RATES_DELAY_SECS_DEFAULT));
        ratesService.setPeriod(Duration.seconds(RATES_PERIOD_SECS));
        ratesService.setRestartOnFailure(true);

        ratesService.setOnSucceeded(successEvent -> {
            EventManager.get().post(ratesService.getValue());
        });

        return ratesService;
    }

    private VersionCheckService createVersionCheckService() {
        VersionCheckService versionCheckService = new VersionCheckService();
        versionCheckService.setDelay(Duration.seconds(10));
        versionCheckService.setPeriod(Duration.hours(VERSION_CHECK_PERIOD_HOURS));
        versionCheckService.setRestartOnFailure(true);

        versionCheckService.setOnSucceeded(successEvent -> {
            VersionUpdatedEvent event = versionCheckService.getValue();
            if(event != null) {
                EventManager.get().post(event);
            }
        });

        return versionCheckService;
    }

    private Hwi.ScheduledEnumerateService createDeviceEnumerateService() {
        Hwi.ScheduledEnumerateService enumerateService = new Hwi.ScheduledEnumerateService(null);
        enumerateService.setPeriod(Duration.seconds(Config.get().getEnumerateHwPeriod()));
        enumerateService.setOnSucceeded(workerStateEvent -> {
            List<Device> devices = enumerateService.getValue();

            //Null devices are returned if the app is currently prompting for a pin (the enumerate would clear the pin screen) or another device operation is in progress
            if(devices != null) {
                //If another instance of HWI is currently accessing the usb interface, HWI returns empty device models. Ignore this run if that happens
                List<Device> validDevices = devices.stream().filter(device -> device.getModel() != null).collect(Collectors.toList());
                if(validDevices.size() == devices.size()) {
                    Platform.runLater(() -> EventManager.get().post(new UsbDeviceEvent(devices)));
                }
            }
        });

        return enumerateService;
    }

    private TorService createTorService() {
        TorService torService = new TorService();
        torService.setPeriod(Duration.hours(1000));
        torService.setRestartOnFailure(true);

        torService.setOnRunning(workerStateEvent -> {
            EventManager.get().post(new TorBootStatusEvent());
        });
        torService.setOnSucceeded(workerStateEvent -> {
            Tor.setDefault(torService.getValue());
            torService.cancel();
            if(onlineProperty.get() || Config.get().getMode() == Mode.ONLINE) {
                //The connections that were waiting for Tor, which includes one that failed through the proxy and is waiting to retry. The
                //connections of the other coins are live and are left as they are
                for(com.sparrowwallet.drongo.Coin coin : List.copyOf(awaitingTor)) {
                    ElectrumServer.ConnectionService waiting = connectionServices.get(coin);
                    if(waiting != null) {
                        restartService(waiting);
                    }
                }
                awaitingTor.clear();
                restartServices();
            }
            EventManager.get().post(new TorReadyStatusEvent());
        });
        torService.setOnFailed(workerStateEvent -> {
            EventManager.get().post(new TorFailedStatusEvent(workerStateEvent.getSource().getException()));
        });

        return torService;
    }

    private ScheduledService<Void> createPreventSleepService() {
        ScheduledService<Void> preventSleepService = new ScheduledService<Void>() {
            @Override
            protected Task<Void> createTask() {
                return new Task<>() {
                    protected Void call() {
                        try {
                            Robot robot = new Robot();
                            robot.keyRelease(KeyEvent.VK_F16);
                        } catch(Exception e) {
                            log.debug("Error preventing sleep", e);
                        }

                        return null;
                    }
                };
            }
        };

        preventSleepService.setPeriod(Duration.minutes(1));
        return preventSleepService;
    }

    public void setPreventSleep(boolean preventSleep) {
        if(preventSleepService != null) {
            if(preventSleep) {
                restartService(preventSleepService);
            } else {
                preventSleepService.cancel();
            }
        }
    }

    //The fee rates of the given coin, fetched over its own connection. Null for the focused coin. A fetch still in flight for the coin is
    //left to finish, and does not hold back the fetch of another coin
    private void fetchFeeRates(com.sparrowwallet.drongo.Coin coin) {
        com.sparrowwallet.drongo.Coin ratesCoin = coin == null ? com.sparrowwallet.drongo.Coin.get() : coin;
        ElectrumServer.FeeRatesService running = feeRatesServices.get(ratesCoin);
        if(started && (running == null || !running.isRunning()) && Config.get().getMode() != Mode.OFFLINE) {
            ElectrumServer.FeeRatesService feeRatesService = createFeeRatesService(ratesCoin);
            feeRatesServices.put(ratesCoin, feeRatesService);
            feeRatesService.start();
        }
    }

    private void fetchBlockSummaries(List<NewBlockEvent> newBlockEvents) {
        //Each chain's blocks are summarised over the connection that announced them
        Map<com.sparrowwallet.drongo.Coin, List<NewBlockEvent>> coinBlockEvents = new LinkedHashMap<>();
        for(NewBlockEvent newBlockEvent : newBlockEvents) {
            coinBlockEvents.computeIfAbsent(getEventCoin(newBlockEvent.getCoin()), coin -> new ArrayList<>()).add(newBlockEvent);
        }

        for(Map.Entry<com.sparrowwallet.drongo.Coin, List<NewBlockEvent>> entry : coinBlockEvents.entrySet()) {
            fetchCoinBlockSummaries(entry.getKey(), entry.getValue());
        }
    }

    private void fetchCoinBlockSummaries(com.sparrowwallet.drongo.Coin coin, List<NewBlockEvent> newBlockEvents) {
        if(isConnected(coin)) {
            ElectrumServer.BlockSummaryService blockSummaryService = new ElectrumServer.BlockSummaryService(coin, newBlockEvents);
            blockSummaryService.setOnSucceeded(_ -> {
                EventManager.get().post(blockSummaryService.getValue());
            });
            blockSummaryService.setOnFailed(failedState -> {
                log.error("Error fetching block summaries", failedState.getSource().getException());
            });
            blockSummaryService.start();
        }
    }

    public static boolean isTorRunning() {
        return Tor.getDefault() != null;
    }

    //Until internal Tor is running there is no proxy for requests that must use it, and these would otherwise be made directly
    public static boolean isWaitingForTor() {
        return Config.get().requiresInternalTor() && !isTorRunning();
    }

    public static boolean isTorStarting() {
        return get().torService != null && get().torService.getState() == Worker.State.RUNNING;
    }

    public static boolean isUsingProxy() {
        return isTorRunning() || Config.get().isUseProxy();
    }

    public static Proxy getProxy() {
        return getProxy(TOR_DEFAULT_PROXY_CIRCUIT_ID);
    }

    public static Proxy getProxy(String proxyCircuitId) {
        Config config = Config.get();
        Proxy proxy = null;
        if(config.isUseProxy() && config.getProxyServer() != null) {
            HostAndPort proxyHostAndPort = HostAndPort.fromString(config.getProxyServer());
            InetSocketAddress proxyAddress = new InetSocketAddress(proxyHostAndPort.getHost(), proxyHostAndPort.getPortOrDefault(ProxyTcpOverTlsTransport.DEFAULT_PROXY_PORT));
            proxy = new Proxy(Proxy.Type.SOCKS, proxyAddress);
        } else if(AppServices.isTorRunning()) {
            proxy = Tor.getDefault().getProxy();
        }

        //Setting new proxy authentication credentials will force a new Tor circuit to be created
        if(proxy != null) {
            Authenticator.setDefault(new Authenticator() {
                public PasswordAuthentication getPasswordAuthentication() {
                    return (new PasswordAuthentication("user", proxyCircuitId.toCharArray()));
                }
            });
        }

        return proxy;
    }

    public static void initialize(Application application) {
        INSTANCE = new AppServices(application, new DefaultInteractionServices());
    }

    public static void initialize(Application application, InteractionServices interactionServices) {
        INSTANCE = new AppServices(application, interactionServices);
    }

    public static AppServices get() {
        return INSTANCE;
    }

    public static InteractionServices getInteractionServices() {
        return get().interactionServices;
    }

    //Synchronized: asked from the task threads of several coins at once, which must not each make a client or change its proxy halfway
    public static synchronized HttpClientService getHttpClientService() {
        HostAndPort torProxy = getTorProxy();
        if(httpClientService == null) {
            httpClientService = new HttpClientService(torProxy);
        } else {
            if(!Objects.equals(httpClientService.getTorProxy(), torProxy)) {
                httpClientService.setTorProxy(getTorProxy());
            }
        }

        return httpClientService;
    }

    public static HostAndPort getTorProxy() {
        return AppServices.isTorRunning() ?
                Tor.getDefault().getProxyHostAndPort() :
                (Config.get().getProxyServer() == null || Config.get().getProxyServer().isEmpty() || !Config.get().isUseProxy() ? null : HostAndPort.fromString(Config.get().getProxyServer()));
    }

    public static AppController newAppWindow(Stage stage) {
        try {
            FXMLLoader appLoader = new FXMLLoader(AppServices.class.getResource("app.fxml"));
            Parent root = appLoader.load();
            AppController appController = appLoader.getController();
            com.sparrowwallet.sparrow.control.BrandingHelper.apply(root);

            Scene scene = new Scene(root);
            scene.getStylesheets().add(AppServices.class.getResource("app.css").toExternalForm());

            stage.setTitle(SparrowWallet.APP_NAME);
            stage.setMinWidth(750);
            stage.setMinHeight(708);
            stage.setScene(scene);
            stage.getIcons().add(getWindowIcon());

            appController.initializeView();
            stage.show();
            return appController;
        } catch(IOException e) {
            log.error("Could not load app FXML", e);
            throw new IllegalStateException(e);
        }
    }

    public static void runAfterDelay(long delay, Runnable runnable) {
        if(delay <= 0) {
            if(Platform.isFxApplicationThread()) {
                runnable.run();
            } else {
                Platform.runLater(runnable);
            }
        } else {
            ScheduledService<Void> delayService = new ScheduledService<>() {
                @Override
                protected Task<Void> createTask() {
                    return new Task<>() {
                        @Override
                        protected Void call() {
                            return null;
                        }
                    };
                }
            };
            delayService.setOnSucceeded(_ -> {
                delayService.cancel();
                runnable.run();
            });
            delayService.setDelay(Duration.millis(delay));
            delayService.start();
        }
    }

    private static Image getWindowIcon() {
        if(windowIcon == null) {
            String iconPath = SparrowWallet.isUnified() ? "/image/sparrow-scrypt-icon.png" : "/image/sparrow-icon.png";
            windowIcon = new Image(SparrowWallet.class.getResourceAsStream(iconPath));
        }

        return windowIcon;
    }

    public static boolean isReducedWindowHeight() {
        Window activeWindow = getActiveWindow();
        return (activeWindow != null && activeWindow.getHeight() < getReducedWindowHeight());
    }

    public static boolean isReducedWindowHeight(Node node) {
        return (node.getScene() != null && node.getScene().getWindow().getHeight() < getReducedWindowHeight());
    }

    private static double getReducedWindowHeight() {
        return OsType.getCurrent() != OsType.MACOS ? 802d : 768d;  //Check for menu bar of ~34px
    }

    public Application getApplication() {
        return application;
    }

    public void minimizeStage(Stage stage) {
        if(trayManager == null) {
            trayManager = new TrayManager();
        }

        trayManager.addStage(stage);
        stage.hide();
    }

    public static void onEscapePressed(Scene scene, Runnable runnable) {
        scene.setOnKeyPressed(event -> {
            if(event.getCode() == KeyCode.ESCAPE) {
                runnable.run();
            }
        });
    }

    //Text areas holding keys, addresses, scripts or messages to sign never need a typed tab character, so Tab moves focus on rather than trapping keyboard users
    public static void moveFocusOnTab(Node node) {
        node.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, event -> {
            if(event.getCode() == KeyCode.TAB && !event.isShortcutDown() && !event.isControlDown() && !event.isAltDown()) {
                node.requestFocusTraversal(event.isShiftDown() ? TraversalDirection.PREVIOUS : TraversalDirection.NEXT);
                event.consume();
            }
        });
    }

    //Menu buttons consume Escape even when their menu is closed, and tables consume it even when no cell is being edited, so Escape on a
    //split button or in a table such as the search results did not close its dialog. Like a combo box, these pass Escape on to their parent.
    public static void forwardUnusedEscape() {
        Window.getWindows().addListener((ListChangeListener<Window>)change -> {
            while(change.next()) {
                for(Window window : change.getAddedSubList()) {
                    window.removeEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, FORWARD_UNUSED_ESCAPE);
                    window.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, FORWARD_UNUSED_ESCAPE);
                }
            }
        });
    }

    private static boolean isEscapeUnused(Node node) {
        return switch(node) {
            case MenuButton menuButton -> !menuButton.isShowing();
            case TableView<?> tableView -> tableView.getEditingCell() == null;
            case TreeTableView<?> treeTableView -> treeTableView.getEditingCell() == null;
            default -> false;
        };
    }

    //Charts make every data point a Tab stop while a screen reader is on, including points created before it started.
    //The charts here are read as a one-line summary, so their points are kept out of the Tab order.
    public static void keepChartPointsOutOfTabOrder(ObservableList<Node> plotChildren) {
        plotChildren.addListener((ListChangeListener<Node>)change -> {
            while(change.next()) {
                for(Node node : change.getAddedSubList()) {
                    node.focusTraversableProperty().removeListener(NOT_FOCUS_TRAVERSABLE);
                    node.focusTraversableProperty().addListener(NOT_FOCUS_TRAVERSABLE);
                    node.setFocusTraversable(false);
                }
            }
        });
    }

    public Map<Wallet, Storage> getOpenWallets() {
        Map<Wallet, Storage> openWallets = new LinkedHashMap<>();
        for(List<WalletTabData> walletTabDataList : walletWindows.values()) {
            for(WalletTabData walletTabData : walletTabDataList) {
                openWallets.put(walletTabData.getWallet(), walletTabData.getStorage());
            }
        }

        return openWallets;
    }

    public static void verifySilentPaymentScripts(Wallet signingWallet, PSBT psbt) throws InvalidSilentPaymentException {
        if(signingWallet != null) {
            signingWallet.verifySilentPaymentScripts(psbt);
        } else if(psbt != null && psbt.hasSilentPaymentOutputs()) {
            //A PSBT has no signing wallet until it is finalized, so its outputs are proven against the open wallet providing all of its inputs
            Optional<Wallet> optInputWallet = get().getOpenWallets().keySet().stream()
                    .filter(wallet -> wallet.getSigningNodes(psbt).size() == psbt.getPsbtInputs().size()).findFirst();
            if(optInputWallet.isPresent()) {
                optInputWallet.get().verifySilentPaymentScripts(psbt);
            }
        }
    }

    public Wallet getWallet(String walletId) {
        return getOpenWallets().entrySet().stream().filter(entry -> entry.getValue().getWalletId(entry.getKey()).equals(walletId)).map(Map.Entry::getKey).findFirst().orElse(null);
    }

    public WalletTransaction getCreatedTransaction(Set<BlockTransactionHashIndex> utxos) {
        for(List<WalletTabData> walletTabDataList : walletWindows.values()) {
            for(WalletTabData walletTabData : walletTabDataList) {
                if(walletTabData.getWalletForm().getCreatedWalletTransaction() != null && utxos.equals(walletTabData.getWalletForm().getCreatedWalletTransaction().getSelectedUtxos().keySet())) {
                    return walletTabData.getWalletForm().getCreatedWalletTransaction();
                }
            }
        }

        return null;
    }

    public Window getWindowForWallet(String walletId) {
        Optional<Window> optWindow = walletWindows.entrySet().stream().filter(entry -> entry.getValue().stream().anyMatch(walletTabData -> walletTabData.getWalletForm().getWalletId().equals(walletId))).map(Map.Entry::getKey).findFirst();
        return optWindow.orElse(null);
    }

    //The window already showing this real file, matched by the file itself (link, letter case and mapped drive resolved), not by the
    //wallet id, which is built from the path text and so misses a second spelling of the same file. Null when no window shows it.
    public Window getWindowForWalletFile(File walletFile) {
        for(Map.Entry<Window, List<WalletTabData>> entry : walletWindows.entrySet()) {
            for(WalletTabData walletTabData : entry.getValue()) {
                File openFile = walletTabData.getStorage().getWalletFile();
                if(openFile != null && isSameWalletFile(openFile, walletFile)) {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    //The open wallet already showing this real file, so its own wallet and storage (not the just-loaded one at another spelling) can
    //select the right tab. Matched by the file itself, as above.
    public WalletTabData getOpenWalletDataForFile(File walletFile) {
        for(List<WalletTabData> walletTabDataList : walletWindows.values()) {
            for(WalletTabData walletTabData : walletTabDataList) {
                File openFile = walletTabData.getStorage().getWalletFile();
                if(openFile != null && isSameWalletFile(openFile, walletFile)) {
                    return walletTabData;
                }
            }
        }
        return null;
    }

    private static boolean isSameWalletFile(File a, File b) {
        try {
            return Files.isSameFile(a.toPath(), b.toPath());
        } catch(IOException e) {
            return a.getAbsoluteFile().equals(b.getAbsoluteFile());
        }
    }

    public Window getWindowForPSBT(PSBT psbt) {
        Optional<Window> optWindow = walletWindows.entrySet().stream().filter(entry -> entry.getValue().stream().anyMatch(walletTabData -> walletTabData.getWallet().canSign(psbt))).map(Map.Entry::getKey).findFirst();
        return optWindow.orElse(null);
    }

    public double getWalletWindowMaxX() {
        return walletWindows.keySet().stream().mapToDouble(Window::getX).max().orElse(0d);
    }

    //The connection service of the coin in front, or null where it has none. The coin in front and not the coin of a scope: these questions
    //are about the app as the user sees it, and are also asked while a wallet of another coin is being opened under its own scope
    private static ElectrumServer.ConnectionService focusedConnectionService() {
        return get().connectionServices.get(com.sparrowwallet.drongo.Coin.getGlobal());
    }

    /** Whether the connection of the coin in front is being made, for the interface as a whole. */
    public static boolean isConnecting() {
        ElectrumServer.ConnectionService service = focusedConnectionService();
        return service != null && service.isConnecting();
    }

    /**
     * Whether the connection of the coin in front is up, for the interface as a whole. Code acting for a wallet or a connection event asks
     * isConnected(coin), which names the coin.
     */
    public static boolean isConnected() {
        if(!onlineProperty.get()) {
            return false;
        }

        ElectrumServer.ConnectionService service = focusedConnectionService();
        return service != null && service.isConnected();
    }

    /**
     * Stops every coin's connection, and returns whether any was running. For the server settings, which are then edited with nothing
     * reading them.
     */
    public static boolean cancelConnection() {
        AppServices appServices = get();
        boolean running = false;
        for(ElectrumServer.ConnectionService service : appServices.connectionServices.values()) {
            running |= service.isRunning();
        }

        if(running) {
            connectionStates.offline();
            onlineProperty.set(false);
            appServices.cancelConnections();
            return true;
        }

        return false;
    }

    public static BooleanProperty onlineProperty() {
        return onlineProperty;
    }

    /**
     * Whether the user wants the app online, which is one choice for every coin. It is not whether anything is connected: the online property
     * above is also turned off by a connection that fails, while the app goes on trying because this still holds.
     */
    public static boolean isOnlineWanted() {
        return Config.get().getMode() == Mode.ONLINE;
    }

    static final String SERVER_TRUSTED_MESSAGE = "Balances and confirmations are what this server reports. The wallet does not check them itself. " +
            "Before you hand over something valuable, look up the payment in a second place too, for example a block explorer run by somebody else. " +
            "A server of your own is the safest choice.";

    /** What the connection of the given coin is doing. A coin with no connection of its own is not connected, whatever another coin's is. */
    public static CoinConnectionState getConnectionState(com.sparrowwallet.drongo.Coin coin) {
        return connectionStates.get(coin);
    }

    /** Whether the given coin's server is connected, as the connection events have reported it. */
    public static boolean isConnected(com.sparrowwallet.drongo.Coin coin) {
        return connectionStates.isConnected(coin);
    }

    /**
     * Reads a setting of the given coin. The settings resolve the coin the calling thread is scoped to, so the scope is held for the read alone:
     * never across a dialog, an event post or the start of a service, each of which would then run as that coin. With no coin the read is made
     * as the caller stands.
     */
    static <T> T forCoin(com.sparrowwallet.drongo.Coin coin, Supplier<T> read) {
        if(coin == null) {
            return read.get();
        }

        com.sparrowwallet.drongo.Coin previousCoin = com.sparrowwallet.drongo.Coin.beginScope(coin);
        try {
            return read.get();
        } finally {
            com.sparrowwallet.drongo.Coin.endScope(previousCoin);
        }
    }

    /** The type of server configured for the given coin, or for the focused coin where none is given. */
    public static ServerType getServerType(com.sparrowwallet.drongo.Coin coin) {
        return forCoin(coin, () -> Config.get().getServerType());
    }

    /**
     * Whether what the given coin's server reports is taken as it is. The wallet does not check a confirmation against the chain for any coin
     * (Network.supportsHeaderVerification), whether the server is an Electrum or an Esplora one, and cannot know who runs it. Only a coin node is
     * known to be one the user set up.
     */
    static boolean isServerTrusted(com.sparrowwallet.drongo.Coin coin) {
        return getServerType(coin) != ServerType.BITCOIN_CORE;
    }

    /** What the status bar says once the given coin, or the focused one where none is given, is connected. The server and the height come first, as a narrow window cuts the end. */
    static String connectedStatus(com.sparrowwallet.drongo.Coin coin, Integer blockHeight) {
        return connectedTo(coin, blockHeight) + (isServerTrusted(coin) ? ". Confirmations are not checked by the wallet." : "");
    }

    /** The tooltip of the server switch for a coin that is connected. */
    static String connectedTooltip(com.sparrowwallet.drongo.Coin coin, Integer blockHeight) {
        return connectedTo(coin, blockHeight) + (isServerTrusted(coin) ? "\n" + SERVER_TRUSTED_MESSAGE : "") +
                (getServerType(coin) == ServerType.PUBLIC_ELECTRUM_SERVER ? "\nWarning! You are connected to a public server and sharing your transaction data with it.\nFor better privacy, consider using your own Litecoin Core node or private Electrum server." : "");
    }

    private static String connectedTo(com.sparrowwallet.drongo.Coin coin, Integer blockHeight) {
        return "Connected to " + getServerDisplayName(coin) + (blockHeight != null ? " at height " + blockHeight : "");
    }

    /** The display name of the server configured for the given coin, or for the focused coin where none is given. */
    public static String getServerDisplayName(com.sparrowwallet.drongo.Coin coin) {
        return forCoin(coin, () -> Config.get().getServerDisplayName());
    }

    /**
     * The coin meant by a caller that names none: the coin its thread is scoped to, and outside a scope the focused coin on the application
     * thread only, where it is the coin of the tab in front. On any other thread without a scope this fails naming the caller, as the lookup of
     * a connection does (CoinConnections.currentCoin), so that a tip or a fee rate of the focused coin is never taken for another chain's.
     * Code acting for a wallet passes the wallet's coin instead.
     */
    private static com.sparrowwallet.drongo.Coin currentCoin() {
        return CoinConnections.currentCoin();
    }

    /** The height of the focused coin's chain tip, for the interface. See getCurrentBlockHeight(Coin) for a wallet. */
    public static Integer getCurrentBlockHeight() {
        return getCurrentBlockHeight(currentCoin());
    }

    /**
     * The height of the tip the given coin's server last announced, or null where none has. Never another coin's height: a wallet takes the
     * height of its own chain or none.
     */
    public static Integer getCurrentBlockHeight(com.sparrowwallet.drongo.Coin coin) {
        return chainState.getHeight(coin);
    }

    public static BlockHeader getLatestBlockHeader() {
        return getLatestBlockHeader(currentCoin());
    }

    public static BlockHeader getLatestBlockHeader(com.sparrowwallet.drongo.Coin coin) {
        ChainTip tip = chainState.getTip(coin);
        return tip == null ? null : tip.header();
    }

    /**
     * The chain tip as the server of the focused coin (or of the coin the thread is scoped to) last announced it, whose height and header are written
     * together. A reader needing both must take them from one of these, since the two accessors above read the tip separately and can straddle a new
     * block, pairing a new height with the previous header.
     */
    public static ChainTip getAnnouncedTip() {
        return getAnnouncedTip(currentCoin());
    }

    /** The chain tip the given coin's server last announced, or null where none has. */
    public static ChainTip getAnnouncedTip(com.sparrowwallet.drongo.Coin coin) {
        return chainState.getTip(coin);
    }

    /** Sets the tip of the coin the no argument accessors above read, so that what is set here is what they return. */
    public static void setAnnouncedTip(ChainTip announcedTip) {
        setAnnouncedTip(currentCoin(), announcedTip);
    }

    public static void setAnnouncedTip(com.sparrowwallet.drongo.Coin coin, ChainTip announcedTip) {
        chainState.setTip(coin, announcedTip);
    }

    public static Map<Integer, BlockSummary> getBlockSummaries() {
        return getBlockSummaries(com.sparrowwallet.drongo.Coin.get());
    }

    public static Map<Integer, BlockSummary> getBlockSummaries(com.sparrowwallet.drongo.Coin coin) {
        return blockSummaries.get(coin);
    }

    /** The default fee rate of the focused coin, for the interface. Code acting for a wallet passes the wallet's coin. */
    public static Double getDefaultFeeRate() {
        return getDefaultFeeRate(com.sparrowwallet.drongo.Coin.get());
    }

    /** The given coin's fee rate for the default block target, or its fallback rate until its server has reported rates. */
    public static Double getDefaultFeeRate(com.sparrowwallet.drongo.Coin coin) {
        int defaultTarget = TARGET_BLOCKS_RANGE.get((TARGET_BLOCKS_RANGE.size() / 2) - 1);
        Map<Integer, Double> coinFeeRates = getTargetBlockFeeRates(coin);
        return coinFeeRates == null ? getFallbackFeeRate(coin) : coinFeeRates.get(defaultTarget);
    }

    public static Double getMinimumFeeRate() {
        return getMinimumFeeRate(com.sparrowwallet.drongo.Coin.get());
    }

    public static Double getMinimumFeeRate(com.sparrowwallet.drongo.Coin coin) {
        //Rates are absent until this coin's server has reported, which is every switch to a coin not yet
        //connected in this session
        Map<Integer, Double> coinFeeRates = getTargetBlockFeeRates(coin);
        Optional<Double> optMinFeeRate = coinFeeRates == null ? Optional.empty() : coinFeeRates.values().stream().min(Double::compareTo);
        Double minRate = optMinFeeRate.orElse(getFallbackFeeRate(coin));
        return Math.max(minRate, Transaction.DUST_RELAY_TX_FEE);
    }

    private static List<Double> baseFeeRatesRange(com.sparrowwallet.drongo.Coin coin) {
        //Litecoin keeps Bitcoin's fee scale; the other Scrypto chains have ~1000x higher nominal fees.
        return coin == com.sparrowwallet.drongo.Coin.LITECOIN ? LONG_FEE_RATES_RANGE : HIGH_FEE_RATES_RANGE;
    }

    /** The long fee range of the focused coin, for the interface. A slider made for a wallet passes the wallet's coin. */
    public static List<Double> getLongFeeRatesRange() {
        return getLongFeeRatesRange(currentCoin());
    }

    public static List<Double> getLongFeeRatesRange(com.sparrowwallet.drongo.Coin coin) {
        Double minimumRelayFeeRate = getKnownMinimumRelayFeeRate(coin);
        if(minimumRelayFeeRate == null || minimumRelayFeeRate >= Transaction.DEFAULT_MIN_RELAY_FEE) {
            return baseFeeRatesRange(coin);
        } else {
            List<Double> longFeeRatesRange = new ArrayList<>();
            longFeeRatesRange.add(minimumRelayFeeRate);
            longFeeRatesRange.addAll(baseFeeRatesRange(coin));
            return longFeeRatesRange;
        }
    }

    /**
     * The fee rate a slider tick stands for. The ranges change length with the connected coin and its server's minimum fee,
     * and a layout pass can still ask for a tick of the range the slider was last sized for, so the tick is kept within this one.
     */
    public static Double feeRateAtTick(List<Double> range, double tick) {
        return range.get(Math.max(0, Math.min((int)tick, range.size() - 1)));
    }

    public static List<Double> getFeeRatesRange() {
        return getFeeRatesRange(currentCoin());
    }

    public static List<Double> getFeeRatesRange(com.sparrowwallet.drongo.Coin coin) {
        Double minimumRelayFeeRate = getKnownMinimumRelayFeeRate(coin);
        if(minimumRelayFeeRate == null || minimumRelayFeeRate >= Transaction.DEFAULT_MIN_RELAY_FEE) {
            List<Double> base = baseFeeRatesRange(coin);
            return base.subList(0, base.size() - 3);
        } else {
            List<Double> longFeeRatesRange = getLongFeeRatesRange(coin);
            return longFeeRatesRange.subList(0, longFeeRatesRange.size() - 4);
        }
    }

    public static Double getNextBlockMedianFeeRate() {
        return getNextBlockMedianFeeRate(com.sparrowwallet.drongo.Coin.get());
    }

    public static Double getNextBlockMedianFeeRate(com.sparrowwallet.drongo.Coin coin) {
        Double nextBlockMedianFeeRate = blockSummaries.getNextBlockMedianFeeRate(coin);
        //The default of the coin asked about, not of the focused one: the two are on different fee scales
        return nextBlockMedianFeeRate == null ? getDefaultFeeRate(coin) : nextBlockMedianFeeRate;
    }

    public static double getFallbackFeeRate() {
        return getFallbackFeeRate(com.sparrowwallet.drongo.Coin.get());
    }

    public static double getFallbackFeeRate(com.sparrowwallet.drongo.Coin coin) {
        //Never below the coin's recommended rate: a flat 1 sat/vB on testnet (or 20 on mainnet) is under DINGO's and LKY's floor
        return coin.getFallbackFeeRate(Network.get());
    }

    /** The target block fee rates of the focused coin, for the interface. Code acting for a wallet passes the wallet's coin. */
    public static Map<Integer, Double> getTargetBlockFeeRates() {
        return getTargetBlockFeeRates(com.sparrowwallet.drongo.Coin.get());
    }

    public static Map<Integer, Double> getTargetBlockFeeRates(com.sparrowwallet.drongo.Coin coin) {
        //Null when this coin has not reported rates yet, which every caller already handles by falling back
        return targetBlockFeeRates.get(coin);
    }

    /** The mempool histogram of the focused coin, for the interface. */
    public static TreeMap<Date, Set<MempoolRateSize>> getMempoolHistogram() {
        return getMempoolHistogram(currentCoin());
    }

    /** The mempool histogram of the given coin, which is empty until its server has reported a mempool. Never null. */
    public static TreeMap<Date, Set<MempoolRateSize>> getMempoolHistogram(com.sparrowwallet.drongo.Coin coin) {
        return chainState.getMempoolHistogram(coin);
    }

    public static Double getConfiguredMinimumRelayFeeRate(Config config) {
        return config.getMinRelayFeeRate() >= 0d && config.getMinRelayFeeRate() < Transaction.DEFAULT_MIN_RELAY_FEE ? config.getMinRelayFeeRate() : null;
    }

    //The rate in use for the coin where one is known: its server's, or failing that the one the configuration held at startup. Null where
    //there is neither, which the fee ranges tell apart from the default
    private static Double getKnownMinimumRelayFeeRate(com.sparrowwallet.drongo.Coin coin) {
        Double minimumRelayFeeRate = chainState.getMinimumRelayFeeRate(coin);
        return minimumRelayFeeRate == null ? configuredMinimumRelayFeeRate : minimumRelayFeeRate;
    }

    /** The minimum relay fee rate of the focused coin, for the interface. */
    public static Double getMinimumRelayFeeRate() {
        return getMinimumRelayFeeRate(currentCoin());
    }

    /** The minimum relay fee rate in use for the given coin: the default where neither its server nor the configuration has set one. */
    public static Double getMinimumRelayFeeRate(com.sparrowwallet.drongo.Coin coin) {
        Double minimumRelayFeeRate = getKnownMinimumRelayFeeRate(coin);
        return minimumRelayFeeRate == null ? Transaction.DEFAULT_MIN_RELAY_FEE : minimumRelayFeeRate;
    }

    public static Double getServerMinimumRelayFeeRate() {
        return getServerMinimumRelayFeeRate(currentCoin());
    }

    /** The minimum relay fee rate the given coin's server reported, or null where it has reported none. */
    public static Double getServerMinimumRelayFeeRate(com.sparrowwallet.drongo.Coin coin) {
        return chainState.getServerMinimumRelayFeeRate(coin);
    }

    public static CurrencyRate getFiatCurrencyExchangeRate() {
        //The active coin's rate: the focused wallet's coin on the FX thread, the operating wallet's coin
        //inside a Coin.beginScope bracket. Null (fiat hidden) until that coin's rate has been fetched.
        return fiatCurrencyExchangeRates.get(com.sparrowwallet.drongo.Coin.get());
    }

    /** The exchange rate of the given coin, or null where none has been fetched for it yet. */
    public static CurrencyRate getFiatCurrencyExchangeRate(com.sparrowwallet.drongo.Coin coin) {
        return coin == null ? null : fiatCurrencyExchangeRates.get(coin);
    }

    public static List<Device> getDevices() {
        return devices == null ? new ArrayList<>() : devices;
    }

    public static BitcoinURI getPayjoinURI(PSBT psbt) {
        return psbt == null ? null : payjoinURIs.get(psbt.getTransaction().calculateTxId(false));
    }

    public static void addPayjoinURI(PSBT psbt, BitcoinURI bitcoinURI) {
        if(bitcoinURI.getPayjoinUrl() == null || bitcoinURI.getAddress() == null) {
            throw new IllegalArgumentException("Not a valid payjoin URI");
        }
        payjoinURIs.put(psbt.getTransaction().calculateTxId(false), bitcoinURI);
    }

    public static void clearPayjoinURI(PSBT psbt) {
        if(psbt != null) {
            payjoinURIs.remove(psbt.getTransaction().calculateTxId(false));
        }
    }

    public static void clearTransactionHistoryCache(Wallet wallet) {
        ElectrumServer.clearRetrievedScriptHashes(wallet);

        if(wallet.getPolicyType() == PolicyType.SINGLE_SP && wallet.isValid()) {
            ElectrumServer.releaseSilentPaymentSubscription(wallet.getSilentPaymentScanAddress());
        }

        for(Wallet childWallet : wallet.getChildWallets()) {
            if(childWallet.isNested()) {
                AppServices.clearTransactionHistoryCache(childWallet);
            }
        }
    }

    public static boolean isWalletFile(File file) {
        return Storage.isWalletFile(file);
    }

    /** Changes the public server of the focused coin, for the settings of the coin in front. */
    public boolean changePublicServer() {
        return changePublicServer(com.sparrowwallet.drongo.Coin.get());
    }

    /**
     * Changes the public server of the given coin to another of its own that can serve its open wallets, and returns whether there was one.
     * A failure names the coin of the connection or the wallet that failed, so the server of the coin in front is never the one dropped
     * for it.
     */
    public boolean changePublicServer(com.sparrowwallet.drongo.Coin coin) {
        return changePublicServer(coin, publicServerPolicyTypes(getOpenWallets().keySet(), coin));
    }

    //What a public server of the given coin must support: the policy types of that coin's open wallets, which are the ones it serves
    static List<PolicyType> publicServerPolicyTypes(Collection<Wallet> openWallets, com.sparrowwallet.drongo.Coin coin) {
        List<PolicyType> policyTypes = openWallets.stream().filter(wallet -> wallet.getCoin() == coin).map(Wallet::getPolicyType).filter(Objects::nonNull).collect(Collectors.toList());
        return policyTypes.isEmpty() ? List.of(PolicyType.SINGLE_HD) : policyTypes;
    }

    //The list of public servers and the setting changed are both the given coin's: each resolves the coin of the thread's scope
    static boolean changePublicServer(com.sparrowwallet.drongo.Coin coin, List<PolicyType> policyTypes) {
        return forCoin(coin, () -> {
            Config config = Config.get();
            List<Server> otherServers = PublicElectrumServer.getServers().stream().filter(pes -> pes.supportsAllPolicyTypes(policyTypes))
                    .map(PublicElectrumServer::getServer).filter(server -> !server.equals(config.getPublicElectrumServer())).collect(Collectors.toList());
            if(!otherServers.isEmpty()) {
                config.setPublicElectrumServer(otherServers.get(ThreadLocalRandom.current().nextInt(otherServers.size())));
                return true;
            }
            return false;
        });
    }

    public static Optional<ButtonType> showWarningDialog(String title, String content, ButtonType... buttons) {
        return showAlertDialog(title, content, Alert.AlertType.WARNING, buttons);
    }

    /**
     * Warns, without blocking the connection, that the configured Bitcoin Core node is neither on this computer or local network nor an onion address.
     * Returns whether the warning was shown, so that each settings view can show it once.
     */
    public static boolean showRemoteCoreServerWarning(Config config) {
        Server coreServer = config.getCoreServer();
        if(config.getServerType() == ServerType.BITCOIN_CORE && isRemoteNode(coreServer)) {
            //A host that is not an IP literal is not resolved here, so it can only be reported as unconfirmed
            String location = IpAddressMatcher.isIpLiteral(coreServer.getHost()) ? " is not on" : " could not be confirmed to be on";
            String coreName = com.sparrowwallet.drongo.Coin.get().getCoreName();
            StringBuilder warning = new StringBuilder(coreName + " at " + coreServer.getHostAndPort() + location + " this computer or your local network.\n");
            if(isUsingProxy()) {
                String proxy = config.isUseProxy() ? "configured proxy" : "internal Tor proxy";
                warning.append("\nConnections to " + coreName + " are made directly, and the " + proxy + " is only used for onion addresses. ");
                warning.append("Your IP address will be visible to the node.\n");
            }
            if(coreServer.getProtocol() == Protocol.HTTP) {
                warning.append("\nThe RPC credentials and wallet descriptors sent to it are unencrypted, and can be read by anyone on the network path.\n");
            } else if(Storage.getCertificateFile(coreServer.getHost()) == null) {
                warning.append("\nThe certificate presented by the node on the first connection will be trusted and required on all connections thereafter.\n");
            }
            warning.append("\nConnecting to the " + coreName + " RPC interface over an untrusted network is not recommended by either " + SparrowWallet.APP_NAME + " or " + coreName + ". ");
            warning.append("Consider using a node on this computer or your local network, connecting over a Tor onion address, or tunnelling to it over a VPN or SSH.");

            showWarningDialog("Remote " + coreName + " node", warning.toString());
            return true;
        }

        return false;
    }

    private static boolean isRemoteNode(Server coreServer) {
        if(coreServer == null || coreServer.isOnionAddress()) {
            return false;
        }

        String host = coreServer.getHost();
        if(IpAddressMatcher.isLocalNetworkName(host)) {
            return false;
        }

        if(!IpAddressMatcher.isIpLiteral(host)) {
            //Resolving a hostname here would block the user interface thread, and an unresolved host cannot be shown to be local
            return true;
        }

        try {
            return !IpAddressMatcher.isLocalNetworkAddress(host);
        } catch(IllegalArgumentException e) {
            return true;
        }
    }

    public static Optional<ButtonType> showErrorDialog(String title, String content, ButtonType... buttons) {
        return showAlertDialog(title, content == null ? "See log file (Help menu)" : content, Alert.AlertType.ERROR, buttons);
    }

    public static Optional<ButtonType> showSuccessDialog(String title, String content, ButtonType... buttons) {
        Glyph successGlyph = new Glyph(FontAwesome5.FONT_NAME, FontAwesome5.Glyph.CHECK_CIRCLE);
        successGlyph.getStyleClass().add("success");
        successGlyph.setFontSize(50);

        return showAlertDialog(title, content, Alert.AlertType.INFORMATION, successGlyph, buttons);
    }

    public static Optional<ButtonType> showAlertDialog(String title, String content, Alert.AlertType alertType, ButtonType... buttons) {
        return showAlertDialog(title, content, alertType, null, buttons);
    }

    public static Optional<ButtonType> showAlertDialog(String title, String content, Alert.AlertType alertType, Node graphic, ButtonType... buttons) {
        return getInteractionServices().showAlert(title, content, alertType, graphic, buttons);
    }

    public static void monitorSystemTheme() {
        try {
            Platform.Preferences preferences = Platform.getPreferences();
            systemDarkTheme = preferences.getColorScheme() == ColorScheme.DARK;
            preferences.colorSchemeProperty().addListener((observable, oldValue, colorScheme) -> {
                systemDarkTheme = colorScheme == ColorScheme.DARK;
                if(Config.get().getTheme() == null || Config.get().getTheme() == Theme.SYSTEM) {
                    EventManager.get().post(new ThemeChangedEvent(getActiveTheme()));
                }
            });
        } catch(Exception e) {
            log.warn("Could not read the system color scheme", e);
        }
    }

    public static Theme getActiveTheme() {
        Theme theme = Config.get().getTheme();
        if(theme == null || theme == Theme.SYSTEM) {
            return systemDarkTheme ? Theme.DARK : Theme.LIGHT;
        }

        return theme;
    }

    public static boolean isDarkTheme() {
        return getActiveTheme() == Theme.DARK;
    }

    public static void setStageIcon(Window window) {
        Stage stage = (Stage)window;
        stage.getIcons().add(getWindowIcon());

        if(stage.getScene() != null) {
            String darkCss = AppServices.class.getResource("darktheme.css").toExternalForm();
            if(isDarkTheme() && !stage.getScene().getStylesheets().contains(darkCss)) {
                stage.getScene().getStylesheets().add(darkCss);
            }
            if(Config.get().isChunkAddresses()) {
                stage.getScene().getRoot().getStyleClass().add("chunk-addresses");
            }
            //macOS has no accessibility role for DIALOG and exposes it as an unknown element around the whole dialog
            if(OsType.getCurrent() == OsType.MACOS && stage.getScene().getRoot().getAccessibleRole() == AccessibleRole.DIALOG) {
                stage.getScene().getRoot().setAccessibleRole(AccessibleRole.PARENT);
            }
            //The icon an alert style puts in the dialog header is otherwise read as an unnamed image
            if(stage.getScene().getRoot() instanceof DialogPane dialogPane) {
                Consumer<Node> nameAlertIcon = graphic -> {
                    if(graphic instanceof ImageView && graphic.getAccessibleText() == null) {
                        Stream.of("warning", "error", "information", "confirmation").filter(dialogPane.getStyleClass()::contains).findFirst()
                                .ifPresent(kind -> graphic.setAccessibleText(Character.toUpperCase(kind.charAt(0)) + kind.substring(1)));
                    }
                };
                dialogPane.graphicProperty().addListener((_, _, graphic) -> nameAlertIcon.accept(graphic));
                nameAlertIcon.accept(dialogPane.getGraphic());
            }
        }
    }

    public static Window getActiveWindow() {
        return Stage.getWindows().stream().filter(Window::isFocused).findFirst().orElse(get().walletWindows.keySet().iterator().hasNext() ? get().walletWindows.keySet().iterator().next() : (Stage.getWindows().iterator().hasNext() ? Stage.getWindows().iterator().next() : null));
    }

    public static void setInitialFileName(FileChooser fileChooser, String fileName, String... otherExtensions) {
        fileChooser.setInitialFileName(fileName);

        //The macOS save panel removes the extension from the initial file name, and only restores it from a matching extension filter
        int dot = fileName.lastIndexOf('.');
        if(OsType.getCurrent() == OsType.MACOS && dot > 0 && dot < fileName.length() - 1) {
            Stream.concat(Stream.of(fileName.substring(dot + 1)), Stream.of(otherExtensions)).forEach(extension ->
                    fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(extension.toUpperCase(Locale.ROOT) + " files", "*." + extension)));
        }
    }

    public static void moveToActiveWindowScreen(Dialog<?> dialog) {
        Window activeWindow = getActiveWindow();
        if(activeWindow != null) {
            moveToWindowScreen(activeWindow, dialog);
        }
    }

    public static void moveToActiveWindowScreen(Window newWindow, double newWindowWidth, double newWindowHeight) {
        Window activeWindow = getActiveWindow();
        if(activeWindow != null) {
            moveToWindowScreen(activeWindow, newWindow, newWindowWidth, newWindowHeight);
        }
    }

    public static void moveToWindowScreen(Window currentWindow, Dialog<?> dialog) {
        Window newWindow = dialog.getDialogPane().getScene().getWindow();
        DialogPane dialogPane = dialog.getDialogPane();
        double dialogWidth = dialogPane.getPrefWidth() > 0.0 ? dialogPane.getPrefWidth() : (dialogPane.getWidth() > 0.0 ? dialogPane.getWidth() : 360);
        double dialogHeight = dialogPane.getPrefHeight() > 0.0 ? dialogPane.getPrefHeight() : (dialogPane.getHeight() > 0.0 ? dialogPane.getHeight() : 200);
        moveToWindowScreen(currentWindow, newWindow, dialogWidth, dialogHeight);
    }

    public static void moveToWindowScreen(Window currentWindow, Window newWindow, double newWindowWidth, double newWindowHeight) {
        Screen currentScreen = Screen.getScreens().stream().filter(screen -> screen.getVisualBounds().contains(currentWindow.getX(), currentWindow.getY())).findFirst().orElse(null);
        if(currentScreen != null
                && ((!Double.isNaN(newWindow.getX()) && !Double.isNaN(newWindow.getY())) || !Screen.getPrimary().getVisualBounds().contains(currentWindow.getX(), currentWindow.getY()))
                && !currentScreen.getVisualBounds().contains(newWindow.getX(), newWindow.getY())) {
            double x = currentWindow.getX() + (currentWindow.getWidth() / 2) - (newWindowWidth / 2);
            double y = currentWindow.getY() + (currentWindow.getHeight() / 2.2) - (newWindowHeight / 2);
            newWindow.setX(x);
            newWindow.setY(y);
        }
    }

    //The MWEB explorer used for confidential MWEB transactions, which standard Litecoin explorers (e.g. litecoinspace.org)
    //do not index. It is block-oriented and has no per-transaction page, so we deep-link to the containing block when known.
    public static final String MWEB_EXPLORER_URL = "https://www.mwebexplorer.com";

    public static void openBlockExplorer(String txid) {
        openBlockExplorer(txid, false, 0);
    }

    public static void openBlockExplorer(String txid, boolean mweb, int blockHeight) {
        if(Config.get().isBlockExplorerDisabled()) {
            return;
        }

        if(mweb) {
            //mwebexplorer.com has no per-transaction page; deep-link to the block containing this MWEB transaction once
            //it has confirmed (its height is known), otherwise open the explorer's hash search page.
            String mwebUrl = blockHeight > 0 ? MWEB_EXPLORER_URL + "/blocks/block/" + blockHeight : MWEB_EXPLORER_URL + "/search";
            AppServices.get().getApplication().getHostServices().showDocument(mwebUrl);
            return;
        }

        //Resolved against the active coin, not taken verbatim: a stored explorer can predate the coin the
        //transaction belongs to (a config migrated from Sparrow-LTC holds litecoinspace.org for every coin)
        Server blockExplorer = BlockExplorer.getConfigured(Config.get().getBlockExplorer());
        String url = blockExplorer.getUrl();
        if(url.contains("{0}")) {
            url = url.replace("{0}", txid);
        } else {
            if(Network.get() != Network.MAINNET) {
                url += "/" + Network.get().getName();
            }
            url += "/tx/" + txid;
        }
        AppServices.get().getApplication().getHostServices().showDocument(url);
    }

    static void parseFileUriArguments(List<String> fileUriArguments) {
        for(String fileUri : fileUriArguments) {
            try {
                File file = new File(fileUri.replace("~", System.getProperty("user.home")));
                if(file.exists()) {
                    argFiles.add(file);
                    continue;
                }
                URI uri = new URI(fileUri);
                argUris.add(uri);
            } catch(URISyntaxException e) {
                log.warn("Could not parse " + fileUri + " as a valid file or URI");
            } catch(Exception e) {
                //ignore
            }
        }
    }

    public static void openFileUriArgumentsAfterWalletLoading(Window window) {
        if(!argFiles.isEmpty() || !argUris.isEmpty()) {
            Service<Void> service = new Service<>() {
                @Override
                protected Task<Void> createTask() {
                    return new Task<>() {
                        @Override
                        protected Void call() {
                            Platform.runLater(() -> openFileUriArguments(window));
                            return null;
                        }
                    };
                }
            };
            service.setExecutor(Storage.LoadWalletService.getSingleThreadedExecutor());
            service.start();
        }
    }

    public static void openFileUriArguments(Window window) {
        openFiles(argFiles, window);
        argFiles.clear();

        for(URI argUri : argUris) {
            openURI(argUri);
        }
        argUris.clear();
    }

    private static void openFiles(List<File> files, Window window) {
        final List<File> openFiles = new ArrayList<>(files);
        Platform.runLater(() -> {
            Window openWindow = window;
            if(openWindow == null) {
                openWindow = getActiveWindow();
            }

            if(openWindow instanceof Stage) {
                ((Stage)openWindow).setIconified(false);
                ((Stage)openWindow).setAlwaysOnTop(true);
                ((Stage)openWindow).setAlwaysOnTop(false);
            }

            for(File file : openFiles) {
                if(isWalletFile(file)) {
                    EventManager.get().post(new RequestWalletOpenEvent(openWindow, file));
                } else if(isVerifyDownloadFile(file)) {
                    EventManager.get().post(new RequestVerifyDownloadEvent(openWindow, file));
                } else {
                    EventManager.get().post(new RequestTransactionOpenEvent(openWindow, file));
                }
            }
        });
    }

    private static void openURI(URI uri) {
        Platform.runLater(() -> {
            if("bitcoin".equals(uri.getScheme())) {
                openBitcoinUri(uri);
            } else if(("auth47").equals(uri.getScheme())) {
                openAuth47Uri(uri);
            } else if(("lightning").equals(uri.getScheme())) {
                openLnurlAuthUri(uri);
            }
        });
    }

    public static void addURIHandlers() {
        try {
            if(Desktop.isDesktopSupported()) {
                if(Desktop.getDesktop().isSupported(Desktop.Action.APP_OPEN_FILE)) {
                    Desktop.getDesktop().setOpenFileHandler(openFilesHandler);
                }
                if(Desktop.getDesktop().isSupported(Desktop.Action.APP_OPEN_URI)) {
                    Desktop.getDesktop().setOpenURIHandler(openURIHandler);
                }
            }
        } catch(Exception e) {
            log.error("Could not add URI handler", e);
        }
    }

    private static void openBitcoinUri(URI uri) {
        try {
            BitcoinURI bitcoinURI = new BitcoinURI(uri.toString());
            List<PolicyType> policyTypes = Arrays.asList(PolicyType.values());
            List<ScriptType> scriptTypes = Arrays.asList(ScriptType.ADDRESSABLE_TYPES);
            Wallet wallet = selectWallet(policyTypes, scriptTypes, true, false, "pay from", false);

            if(wallet != null) {
                final Wallet sendingWallet = wallet;
                EventManager.get().post(new SendActionEvent(sendingWallet, new ArrayList<>(sendingWallet.getSpendableUtxos().keySet()), true));
                Platform.runLater(() -> EventManager.get().post(new SendPaymentsEvent(sendingWallet, List.of(bitcoinURI.toPayment(sendingWallet)), bitcoinURI)));
            }
        } catch(Exception e) {
            showErrorDialog("Not a valid bitcoin URI", e.getMessage());
        }
    }

    private static void openAuth47Uri(URI uri) {
        if(isWaitingForTor()) {
            showErrorDialog("Tor Not Running", "Authentication must be done over Tor, which is not yet running. Try again once " + SparrowWallet.APP_NAME + " is connected.");
            return;
        }

        try {
            Auth47 auth47 = new Auth47(uri);
            List<ScriptType> scriptTypes = PaymentCode.SEGWIT_SCRIPT_TYPES;
            Wallet wallet = selectWallet(List.of(PolicyType.SINGLE_HD), scriptTypes, false, true, auth47.getLoginMessage(), true);

            if(wallet != null) {
                try {
                    auth47.sendResponse(wallet);
                    EventManager.get().post(new StatusEvent("Successfully authenticated to " + auth47.getCallback().getHost()));
                } catch(Exception e) {
                    log.error("Error authenticating auth47 URI", e);
                    showErrorDialog("Error authenticating", "Failed to authenticate.\n\n" + e.getMessage());
                }
            }
        } catch(Exception e) {
            log.error("Not a valid auth47 URI", e);
            showErrorDialog("Not a valid auth47 URI", e.getMessage());
        }
    }

    private static void openLnurlAuthUri(URI uri) {
        if(isWaitingForTor()) {
            showErrorDialog("Tor Not Running", "Authentication must be done over Tor, which is not yet running. Try again once " + SparrowWallet.APP_NAME + " is connected.");
            return;
        }

        try {
            LnurlAuth lnurlAuth = new LnurlAuth(uri);
            List<ScriptType> scriptTypes = ScriptType.getAddressableScriptTypes(PolicyType.SINGLE_HD);
            Wallet wallet = selectWallet(List.of(PolicyType.SINGLE_HD), scriptTypes, true, true, lnurlAuth.getLoginMessage(), true);

            if(wallet != null) {
                if(KeysCheck.isLocked(wallet)) {
                    Storage storage = AppServices.get().getOpenWallets().get(wallet);
                    Wallet copy = wallet.copy();
                    WalletPasswordDialog dlg = new WalletPasswordDialog(copy.getMasterName(), WalletPasswordDialog.PasswordRequirement.LOAD);
                    dlg.initOwner(getActiveWindow());
                    Optional<SecureString> password = dlg.showAndWait();
                    if(password.isPresent()) {
                        Storage.KeyDerivationService keyDerivationService = new Storage.KeyDerivationService(storage, password.get(), true);
                        keyDerivationService.setOnSucceeded(workerStateEvent -> {
                            EventManager.get().post(new StorageEvent(storage.getWalletId(wallet), TimedEvent.Action.END, "Done"));
                            ECKey encryptionFullKey = keyDerivationService.getValue();
                            Key key = new Key(encryptionFullKey.getPrivKeyBytes(), storage.getKeyDeriver().getSalt(), EncryptionType.Deriver.ARGON2);
                            try {
                                KeysCheck.decrypt(copy, key);
                                lnurlAuth.sendResponse(copy);
                                EventManager.get().post(new StatusEvent("Successfully authenticated to " + lnurlAuth.getDomain()));
                            } catch(Exception e) {
                                showErrorDialog("Error authenticating", "Failed to authenticate.\n\n" + e.getMessage());
                            } finally {
                                key.clear();
                                password.get().clear();
                            }
                        });
                        keyDerivationService.setOnFailed(workerStateEvent -> {
                            EventManager.get().post(new StorageEvent(storage.getWalletId(wallet), TimedEvent.Action.END, "Failed"));
                            if(keyDerivationService.getException() instanceof InvalidPasswordException) {
                                Optional<ButtonType> optResponse = showErrorDialog("Invalid Password", "The wallet password was invalid. Try again?", ButtonType.CANCEL, ButtonType.OK);
                                if(optResponse.isPresent() && optResponse.get().equals(ButtonType.OK)) {
                                    Platform.runLater(() -> openLnurlAuthUri(uri));
                                }
                            } else {
                                log.error("Error deriving wallet key", keyDerivationService.getException());
                            }
                        });
                        EventManager.get().post(new StorageEvent(storage.getWalletId(wallet), TimedEvent.Action.START, "Decrypting wallet..."));
                        keyDerivationService.start();
                    }
                } else {
                    try {
                        lnurlAuth.sendResponse(wallet);
                        EventManager.get().post(new StatusEvent("Successfully authenticated to " + lnurlAuth.getDomain()));
                    } catch(LnurlAuth.LnurlAuthException e) {
                        showErrorDialog("Error authenticating", "Failed to authenticate.\n\n" + e.getMessage());
                    } catch(Exception e) {
                        log.error("Failed to authenticate using LNURL-auth", e);
                        showErrorDialog("Error authenticating", "Failed to authenticate.\n\n" + e.getMessage());
                    }
                }
            }
        } catch(Exception e) {
            log.error("Not a valid LNURL-auth URI", e);
            showErrorDialog("Not a valid LNURL-auth URI", e.getMessage());
        }
    }

    private static Wallet selectWallet(List<PolicyType> policyTypes, List<ScriptType> scriptTypes, boolean taprootAllowed, boolean privateKeysRequired, String actionDescription, boolean alwaysAsk) {
        Wallet wallet = null;
        List<Wallet> eligibleWallets = get().getOpenWallets().keySet().stream().filter(w -> w.isValid() && policyTypes.contains(w.getPolicyType()) && scriptTypes.contains(w.getScriptType())
                && (!privateKeysRequired || w.getKeystores().stream().allMatch(Keystore::hasPrivateKey))).collect(Collectors.toList());
        Set<Wallet> lockedWallets = get().walletWindows.values().stream().flatMap(List::stream).filter(walletTabData -> walletTabData.getWalletForm().isLocked())
                .map(WalletTabData::getWallet).collect(Collectors.toSet());
        List<Wallet> wallets = eligibleWallets.stream().filter(w -> !lockedWallets.contains(w)).collect(Collectors.toList());
        if(eligibleWallets.isEmpty()) {
            boolean taprootOpen = get().getOpenWallets().keySet().stream().anyMatch(w -> w.getScriptType() == ScriptType.P2TR);
            showErrorDialog("No wallet available", "Open a" + (taprootOpen && !taprootAllowed ? " non-Taproot" : "") + (privateKeysRequired ? " software" : "") + " wallet to " + actionDescription + ".");
        } else if(wallets.isEmpty()) {
            showErrorDialog("Wallet locked", "Unlock a wallet to " + actionDescription + ".");
        } else if(wallets.size() == 1 && !alwaysAsk) {
            wallet = wallets.iterator().next();
        } else {
            ChoiceDialog<Wallet> walletChoiceDialog = new ChoiceDialog<>(wallets.iterator().next(), wallets);
            walletChoiceDialog.initOwner(getActiveWindow());
            walletChoiceDialog.setTitle("Choose Wallet");
            walletChoiceDialog.setHeaderText("Choose a wallet to " + actionDescription);
            walletChoiceDialog.getDialogPane().setGraphic(new DialogImage(DialogImage.Type.SPARROW));
            setStageIcon(walletChoiceDialog.getDialogPane().getScene().getWindow());
            moveToActiveWindowScreen(walletChoiceDialog);
            Optional<Wallet> optWallet = walletChoiceDialog.showAndWait();
            if(optWallet.isPresent()) {
                wallet = optWallet.get();
            }
        }

        return wallet;
    }

    public static boolean disallowAnyInvalidDerivationPaths(Wallet wallet) {
        Optional<ScriptType> optInvalidScriptType = wallet.getKeystores().stream()
                .filter(keystore -> keystore.getKeyDerivation() != null)
                .map(keystore -> wallet.getOtherScriptTypeMatchingDerivation(keystore.getKeyDerivation().getDerivationPath()))
                .filter(Optional::isPresent).map(Optional::get).findFirst();
        if(optInvalidScriptType.isPresent()) {
            ScriptType invalidScriptType = optInvalidScriptType.get();
            boolean includePolicyType = !wallet.getScriptType().getAllowedPolicyTypes().getFirst().equals(invalidScriptType.getAllowedPolicyTypes().getFirst());
            Optional<ButtonType> optType = AppServices.showWarningDialog("Invalid derivation path", "This wallet is using the derivation path for " +
                    invalidScriptType.getDescription(includePolicyType) + ", instead of the derivation path for its defined script type of " + wallet.getScriptType().getDescription(includePolicyType) +
                    ". \n\nDisable derivation path validation to import this wallet?", ButtonType.NO, ButtonType.YES);
            if(optType.isPresent()) {
                if(optType.get() == ButtonType.YES) {
                    Config.get().setValidateDerivationPaths(false);
                    System.setProperty(Wallet.ALLOW_DERIVATIONS_MATCHING_OTHER_SCRIPT_TYPES_PROPERTY, Boolean.toString(true));
                    System.setProperty(Wallet.ALLOW_DERIVATIONS_MATCHING_OTHER_NETWORKS_PROPERTY, Boolean.toString(true));
                } else {
                    return true;
                }
            }
        }

        return false;
    }

    public static final List<Network> WHIRLPOOL_NETWORKS = List.of(Network.MAINNET, Network.TESTNET);

    public static boolean isWhirlpoolCompatible(Wallet wallet) {
        return WHIRLPOOL_NETWORKS.contains(Network.get())
                && wallet.getPolicyType() == PolicyType.SINGLE_HD
                && wallet.getScriptType() != ScriptType.P2TR    //Taproot not yet supported
                && wallet.getKeystores().size() == 1
                && wallet.getKeystores().get(0).hasSeed()
                && wallet.getKeystores().get(0).getSeed().getType() == DeterministicSeed.Type.BIP39
                && wallet.getStandardAccountType() != null
                && StandardAccount.isMixableAccount(wallet.getStandardAccountType());
    }

    public static boolean isWhirlpoolPostmixCompatible(Wallet wallet) {
        return WHIRLPOOL_NETWORKS.contains(Network.get())
                && wallet.getPolicyType() == PolicyType.SINGLE_HD
                && wallet.getScriptType() != ScriptType.P2TR    //Taproot not yet supported
                && wallet.getKeystores().size() == 1
                && wallet.getKeystores().getFirst().getWalletModel() != WalletModel.BITBOX_02; //BitBox02 does not support high account numbers
    }

    public static List<Wallet> addWhirlpoolWallets(Wallet decryptedWallet, String walletId, Storage storage) {
        List<Wallet> childWallets = new ArrayList<>();
        for(StandardAccount whirlpoolAccount : StandardAccount.WHIRLPOOL_ACCOUNTS) {
            if(decryptedWallet.getChildWallet(whirlpoolAccount) == null) {
                Wallet childWallet = SameSeedChildWallets.addWithoutLink(decryptedWallet, wallet -> wallet.addChildWallet(whirlpoolAccount));
                childWallets.add(childWallet);
                EventManager.get().post(new ChildWalletsAddedEvent(storage, decryptedWallet, childWallet));
            }
        }

        return childWallets;
    }

    public static Font getMonospaceFont() {
        return Font.font("Fragment Mono Regular", 13);
    }

    public static boolean isOnWayland() {
        if(OsType.getCurrent() != OsType.UNIX) {
            return false;
        }

        String waylandDisplay = System.getenv("WAYLAND_DISPLAY");
        return waylandDisplay != null && !waylandDisplay.isEmpty();
    }

    @Subscribe
    public void newConnection(ConnectionEvent event) {
        //Everything the connection reports is filed under its own coin, not the focused one: focus can move while a connection is made
        com.sparrowwallet.drongo.Coin eventCoin = getEventCoin(event.getCoin());
        connectionStates.connected(eventCoin);
        setAnnouncedTip(eventCoin, new ChainTip(event.getBlockHeight(), event.getBlockHeader()));
        setBlockHeightProperty(eventCoin, event.getBlockHeight());
        if(getConfiguredMinimumRelayFeeRate(Config.get()) == null) {
            chainState.setMinimumRelayFeeRate(eventCoin, event.getMinimumRelayFeeRate() == null ? Transaction.DEFAULT_MIN_RELAY_FEE : event.getMinimumRelayFeeRate());
        }
        chainState.setServerMinimumRelayFeeRate(eventCoin, event.getMinimumRelayFeeRate());
        //The server that was connected to is the event's coin's, which is recorded in that coin's settings
        forCoin(eventCoin, () -> Config.get().addRecentServer());

        FeeRatesSource feeRatesSource = Config.get().getFeeRatesSource();
        feeRatesSource = (feeRatesSource == null ? FeeRatesSource.getDefault() : feeRatesSource);
        if(feeRatesSource.supportsNetwork(Network.get()) && feeRatesSource.isExternal()) {
            fetchFeeRates(eventCoin);
        }

        Integer eventCoinHeight = getCurrentBlockHeight(eventCoin);
        if(eventCoinHeight == null || !blockSummaries.get(eventCoin).containsKey(eventCoinHeight)) {
            fetchCoinBlockSummaries(eventCoin, Collections.emptyList());
        }
    }

    //The height MwebStatusChecker measures the MWEB sync against. MWEB is Litecoin's, so only Litecoin's tip is written: another chain's
    //height here (Dogecoin's is twice Litecoin's) would be reported as an MWEB sync that is half done
    private static void setBlockHeightProperty(com.sparrowwallet.drongo.Coin coin, int height) {
        if(coin == com.sparrowwallet.drongo.Coin.LITECOIN) {
            System.setProperty(Network.BLOCK_HEIGHT_PROPERTY, Integer.toString(height));
        }
    }

    @Subscribe
    public void connectionStart(ConnectionStartEvent event) {
        connectionStates.connecting(event.getCoin());
    }

    @Subscribe
    public void connectionFailed(ConnectionFailedEvent event) {
        connectionStates.failed(event.getCoin());
    }

    @Subscribe
    public void disconnection(DisconnectionEvent event) {
        connectionStates.disconnected(event.getCoin());
    }

    @Subscribe
    public void usbDevicesFound(UsbDeviceEvent event) {
        devices = Collections.unmodifiableList(event.getDevices());
    }

    @Subscribe
    public void newBlock(NewBlockEvent event) {
        com.sparrowwallet.drongo.Coin eventCoin = getEventCoin(event.getCoin());
        setAnnouncedTip(eventCoin, new ChainTip(event.getHeight(), event.getBlockHeader()));
        setBlockHeightProperty(eventCoin, event.getHeight());
        String status = newBlockStatus(eventCoin, com.sparrowwallet.drongo.Coin.getGlobal(), event.getHeight());
        if(status != null) {
            EventManager.get().post(new StatusEvent(status));
        }
        newBlockSubject.onNext(event);
    }

    /**
     * What the status bar says of a new block, or null to say nothing. The status bar names the server and the height of the coin in front,
     * so only that coin's blocks are announced there: every open coin announces its own, and one of a coin behind read as the height of the
     * coin in front changing to another chain's.
     */
    static String newBlockStatus(com.sparrowwallet.drongo.Coin blockCoin, com.sparrowwallet.drongo.Coin coinInFront, int height) {
        return blockCoin == coinInFront ? "Updating to new block height " + height : null;
    }

    @Subscribe
    public void blockSummary(BlockSummaryEvent event) {
        //Filed under the coin of the task that fetched them, and pruned against that coin's own tip
        com.sparrowwallet.drongo.Coin eventCoin = getEventCoin(event.getCoin());
        blockSummaries.update(eventCoin, event.getBlockSummaryMap(), event.getNextBlockMedianFeeRate(), getCurrentBlockHeight(eventCoin));
    }

    @Subscribe
    public void feesUpdated(FeeRatesUpdatedEvent event) {
        //Filed under the coin whose connection or task produced them, not the focused one - focus can move
        //while a fetch is in flight
        com.sparrowwallet.drongo.Coin ratesCoin = getEventCoin(event.getCoin());
        if(event.getTargetBlockFeeRates() != null) {
            targetBlockFeeRates.put(ratesCoin, event.getTargetBlockFeeRates());
        }
        blockSummaries.setNextBlockMedianFeeRate(ratesCoin, event.getNextBlockMedianFeeRate());
    }

    //The coin an event is filed under: its own, or for an event that names none, the connected coin as before events carried one
    private static com.sparrowwallet.drongo.Coin getEventCoin(com.sparrowwallet.drongo.Coin eventCoin) {
        return eventCoin == null ? getServerCoin() : eventCoin;
    }

    private static com.sparrowwallet.drongo.Coin getServerCoin() {
        com.sparrowwallet.drongo.Coin connectedCoin = ElectrumServer.getConnectedCoin();
        return connectedCoin == null ? com.sparrowwallet.drongo.Coin.get() : connectedCoin;
    }

    @Subscribe
    public void walletPasswordChangeFailed(WalletPasswordChangeFailedEvent event) {
        //A failed password change must not be reported as keeping the previous password. A refusal while the file was held elsewhere
        //changed nothing (first text, second form); any other failure had begun and its state is not known (second text).
        String title;
        String content;
        if(DbPersistence.FILE_OPEN_ELSEWHERE.equals(event.getException().getMessage())) {
            title = PasswordNotChangedException.TITLE;
            content = SettingsWalletForm.OPEN_ELSEWHERE_LAST_GUARD;
        } else {
            title = SettingsWalletForm.CHANGE_NOT_COMPLETE_TITLE;
            content = SettingsWalletForm.changeNotCompleteText(event.getWallet(), event.isPasswordRemoved());
        }
        Platform.runLater(() -> showErrorDialog(title, content));
    }

    @Subscribe
    public void mempoolRateSizes(MempoolRateSizesUpdatedEvent event) {
        //A mempool is one chain's: it is added to the histogram of the coin whose connection reported it
        if(event.getMempoolRateSizes() != null) {
            chainState.addMempoolRateSizes(getEventCoin(event.getCoin()), event.getMempoolRateSizes());
        }
    }

    @Subscribe
    public void feeRateSourceChanged(FeeRatesSourceChangedEvent event) {
        //Perform once-off fee rates retrieval to immediately change displayed rates, which are the focused coin's
        fetchFeeRates(null);
        fetchCoinBlockSummaries(com.sparrowwallet.drongo.Coin.get(), Collections.emptyList());
    }

    @Subscribe
    public void fiatCurrencySelected(FiatCurrencySelectedEvent event) {
        if(ratesService != null) {
            ratesService.cancel();
            //Source or currency changed - previously cached per-coin rates no longer apply
            fiatCurrencyExchangeRates.clear();

            if(Config.get().getMode() != Mode.OFFLINE && event.getExchangeSource() != ExchangeSource.NONE) {
                ratesService = createRatesService(event.getExchangeSource(), event.getCurrency());
                if(!isWaitingForTor()) {
                    ratesService.start();
                }
            }
        }
    }

    @Subscribe
    public void exchangeRatesUpdated(ExchangeRatesUpdatedEvent event) {
        if(event.getCoin() != null && event.getCurrencyRate() != null) {
            fiatCurrencyExchangeRates.put(event.getCoin(), event.getCurrencyRate());
        }
    }

    @Subscribe
    public void versionCheckStatus(VersionCheckStatusEvent event) {
        versionCheckService.cancel();

        if(Config.get().getMode() != Mode.OFFLINE && event.isEnabled() && Network.get() == Network.MAINNET) {
            versionCheckService = createVersionCheckService();
            if(!isWaitingForTor()) {
                versionCheckService.start();
            }
        }
    }

    @Subscribe
    public void openWallets(OpenWalletsEvent event) {
        if(event.getWalletTabDataList().isEmpty()) {
            List<WalletTabData> closedTabData = walletWindows.remove(event.getWindow());
            openWalletTabs = List.copyOf(walletWindows.values().stream().flatMap(Collection::stream).toList());
            if(closedTabData != null && !closedTabData.isEmpty()) {
                EventManager.get().post(new WalletTabsClosedEvent(closedTabData));
            }
        } else {
            walletWindows.put(event.getWindow(), event.getWalletTabDataList());
        }

        List<WalletTabData> allWallets = walletWindows.values().stream().flatMap(Collection::stream).collect(Collectors.toList());
        openWalletTabs = List.copyOf(allWallets);

        Platform.runLater(() -> {
            if(!Window.getWindows().isEmpty()) {
                List<File> walletFiles = allWallets.stream().filter(walletTabData -> walletTabData.getWallet().getMasterWallet() == null).map(walletTabData -> walletTabData.getStorage().getWalletFile()).filter(File::exists).collect(Collectors.toList());
                Config.get().setRecentWalletFiles(Config.get().isLoadRecentWallets() ? walletFiles : Collections.emptyList());
            }
        });

        boolean usbWallet = false;
        for(WalletTabData walletTabData : allWallets) {
            Wallet wallet = walletTabData.getWallet();
            Storage storage = walletTabData.getStorage();

            if(Interface.get() == Interface.DESKTOP && (!storage.getWalletFile().exists() || wallet.containsSource(KeystoreSource.HW_USB) || CardApi.isReaderAvailable())) {
                usbWallet = true;

                if(deviceEnumerateService == null) {
                    deviceEnumerateService = createDeviceEnumerateService();
                }

                if(deviceEnumerateService.getState() == Worker.State.CANCELLED) {
                    deviceEnumerateService.reset();
                }

                if(!deviceEnumerateService.isRunning()) {
                    deviceEnumerateService.start();
                }

                break;
            }
        }

        if(!usbWallet && deviceEnumerateService != null && deviceEnumerateService.isRunning()) {
            deviceEnumerateService.cancel();
            EventManager.get().post(new UsbDeviceEvent(Collections.emptyList()));
        }

        //A coin that keeps its own connection is connected from its first open wallet until its last one closes. The connections of the
        //coins whose wallets stay open are not touched
        matchConnections(null);
    }

    @Subscribe
    public void requestConnect(RequestConnectEvent event) {
        if(Config.get().hasServer()) {
            onlineProperty.set(true);
        }
    }

    @Subscribe
    public void activeCoinChanged(ActiveCoinChangedEvent event) {
        //With a connection per coin every coin with an open wallet is connected already, on a server that pushes or on a web server, and
        //nothing is restarted for any of them. With the setting off the app has one connection that follows the coin in front: the connection
        //of the coin that has left the front is closed and forgotten, and the one that has come to the front is connected under its own
        //server configuration. A service of the new coin that had stopped after a failure is tried again
        matchConnections(event.getCoin());

        //Exchange rates are fetched for the active coin - refetch for the new one
        if(onlineProperty.get() && Config.get().isFetchRates()) {
            restartService(ratesService);
        }
    }

    @Subscribe
    public void requestDisconnect(RequestDisconnectEvent event) {
        //Also where a failed connection has already turned the online property off, so that its listener does not run
        connectionStates.offline();
        onlineProperty.set(false);
        //Ensure services don't try to reconnect later
        Platform.runLater(() -> {
            cancelConnections();
            ratesService.cancel();
            versionCheckService.cancel();
        });
    }

    @Subscribe
    public void walletAddressesChanged(WalletAddressesChangedEvent event) {
        restartBwt(event.getWallet());
    }

    @Subscribe
    public void walletOpening(WalletOpeningEvent event) {
        //Asked of the wallet's own coin: its connection is the one its node is behind, whatever coin is in front
        if(getServerType(event.getWallet().getCoin()) == ServerType.BITCOIN_CORE) {
            Platform.runLater(() -> restartBwt(event.getWallet()));
        }
    }

    @Subscribe
    public void childWalletsAdded(ChildWalletsAddedEvent event) {
        if(event.getChildWallets().stream().anyMatch(Wallet::isNested)) {
            restartBwt(event.getWallet());
        }
    }

    @Subscribe
    public void walletHistoryChanged(WalletHistoryChangedEvent event) {
        if(getServerType(event.getWallet().getCoin()) == ServerType.BITCOIN_CORE && event.getNestedHistoryChangedNodes().stream().anyMatch(node -> node.getTransactionOutputs().isEmpty())) {
            Platform.runLater(() -> restartBwt(event.getWallet()));
        }
    }

    private void restartBwt(Wallet wallet) {
        //The connection of the wallet's own coin, which is the one whose node the wallet is imported into
        ElectrumServer.ConnectionService connectionService = connectionServices.get(wallet.getCoin());
        if(getServerType(wallet.getCoin()) == ServerType.BITCOIN_CORE && connectionService != null && connectionService.isConnectionRunning() && wallet.isValid()) {
            connectionService.cancel();
        }
    }

    @Subscribe
    public void bwtShutdown(BwtShutdownEvent event) {
        //The connection that was shut down is the event's coin's. One whose coin is no longer to be connected is not started again
        ElectrumServer.ConnectionService connectionService = event.getCoin() == null ? null : connectionServices.get(event.getCoin());
        if(onlineProperty().get() && connectionService != null && !connectionService.isRunning()) {
            connectionService.reset();
            connectionService.start();
        }
    }

    @Subscribe
    public void walletHistoryFailed(WalletHistoryFailedEvent event) {
        //The server that failed the load is the wallet's own coin's, and that is the one changed. A wallet whose coin is not connected has not
        //been failed by any server, and the server of the coin in front is not dropped for it
        com.sparrowwallet.drongo.Coin failedCoin = historyFailedCoin(event);
        if(isConnected(failedCoin) && getServerType(failedCoin) == ServerType.PUBLIC_ELECTRUM_SERVER) {
            String currentName = getServerDisplayName(failedCoin);
            ElectrumServer.ConnectionService connectionService = connectionServices.get(failedCoin);
            //With a connection per coin only this coin's connection is made again, and the others are left as they are. With the setting
            //off the app has one connection, which is this coin's, and it is reconnected by going offline and online as before
            boolean ownConnection = Config.get().isConnectionPerCoin();
            if(!ownConnection) {
                onlineProperty.set(false);
            }
            boolean changed = changePublicServer(failedCoin);
            if(changed) {
                log.warn("Failed to fetch wallet history from " + currentName + ", reconnecting to another server...");
            } else {
                //The coin's one public server is connected to again after a wait that grows with each failure in a row, as it is after a
                //failed connection. Reconnecting reads the history of every wallet of the coin again, which a server that is limiting
                //requests would only refuse again. The failed loads of several wallets on one connection count as one failure
                int retrySecs = singleServerRetries.historyFailed(failedCoin);
                log.warn("Failed to fetch wallet history from " + currentName + ", retrying in " + retrySecs + "s");
                if(connectionService != null) {
                    connectionService.setDelay(Duration.seconds(retrySecs));
                }
                EventManager.get().post(new StatusEvent("Wallet load failed: No other public servers available that can serve the open wallets, retrying later..."));
            }
            if(!ownConnection) {
                onlineProperty.set(true);
            } else if(connectionService != null) {
                restartService(connectionService);
            }
        }
    }

    @Subscribe
    public void walletHistoryFinished(WalletHistoryFinishedEvent event) {
        //The coin's server has answered a history load, so its next failure is the first again
        if(SingleServerRetries.isAnswer(event)) {
            singleServerRetries.reset(event.getWallet().getCoin());
        }
    }

    //The coin whose server failed a wallet's history: the one the event names, which is the wallet's
    static com.sparrowwallet.drongo.Coin historyFailedCoin(WalletHistoryFailedEvent event) {
        if(event.getCoin() != null) {
            return event.getCoin();
        }

        return event.getWallet() == null ? null : event.getWallet().getCoin();
    }

    @Subscribe
    public void transactionProofsFailed(TransactionProofsFailedEvent event) {
        showProofsDialog(event, "Transaction Verification Failed", describeProofs(event.getReferences())
                + (event.getReferences().size() == 1 ? " but the proof of inclusion it supplied does not match that block." : " but the proofs of inclusion it supplied do not match those blocks.")
                + " This means the server is either faulty or dishonest, and what it reported may not have been confirmed at all.");
    }

    @Subscribe
    public void transactionProofsRefused(TransactionProofsRefusedEvent event) {
        showProofsDialog(event, "Transaction Verification Refused", describeProofs(event.getReferences())
                + (event.getReferences().size() == 1 ? " which then declined to prove it at that height." : " which then declined to prove them at those heights.")
                + " A server contradicting itself in this way may be faulty or overloaded, and what it reported cannot be taken as confirmed.");
    }

    @Subscribe
    public void unsignedTransactions(UnsignedTransactionsEvent event) {
        String firstId = event.getTxids().iterator().next().toString().substring(0, 8) + "..";
        String content = (event.getTxids().size() == 1 ? "Transaction " + firstId + " was" : event.getTxids().size() + " transactions, the first being " + firstId + ", were")
                + " reported by the connected server as spending from " + event.getWallet().getFullName() + " but " + (event.getTxids().size() == 1 ? "is" : "are")
                + " not validly signed, and " + (event.getTxids().size() == 1 ? "has" : "have") + " not been added to the wallet."
                + " This means the server is either faulty or dishonest.\n\nConsider switching servers.";
        Platform.runLater(() -> showErrorDialog("Invalid Transaction", content));
    }

    @Subscribe
    public void uncheckedTransactions(UncheckedTransactionsEvent event) {
        boolean one = event.getTxids().size() == 1;
        String firstId = event.getTxids().iterator().next().toString().substring(0, 8) + "..";
        String content = (one ? "Transaction " + firstId + " was" : event.getTxids().size() + " transactions, the first being " + firstId + ", were")
                + " reported by the connected server as confirmed and spending from " + event.getWallet().getFullName() + ", but could not be checked, as the"
                + " server did not provide a transaction " + (one ? "it depends" : "they depend") + " on. " + (one ? "It has" : "They have") + " been added to the wallet."
                + "\n\nIf you do not recognise " + (one ? "it" : "them") + ", switch servers.";
        Platform.runLater(() -> showWarningDialog("Unchecked Transaction", content));
    }

    private void showProofsDialog(TransactionProofsEvent event, String title, String content) {
        Platform.runLater(() -> {
            if(event.getWallet() == null) {
                //Reached outside any wallet, so there is no history holding it and nothing to refresh: it is shown at the height the server reported,
                //marked as unproven, and switching servers is the only thing that puts the question to anyone else
                showErrorDialog(title, content + " It is shown at that height marked unverified.\n\nConsider switching servers.");
            } else {
                ButtonType refreshButton = new ButtonType("Refresh Wallet", ButtonBar.ButtonData.OK_DONE);
                Optional<ButtonType> optType = showErrorDialog(title, content + (event.getReferences().size() == 1 ? " It is" : " They are")
                        + " shown as unconfirmed until verified.\n\nConsider switching servers, and refreshing the wallet afterwards.",
                        ButtonType.CANCEL, refreshButton);
                if(optType.isPresent() && optType.get() == refreshButton) {
                    EventManager.get().post(new RequestWalletRefreshEvent(event.getWallet()));
                }
            }
        });
    }

    private static String describeProofs(Set<BlockTransactionHash> references) {
        BlockTransactionHash first = references.iterator().next();
        String firstId = first.getHashAsString().substring(0, 8) + "..";
        if(references.size() == 1) {
            return "Transaction " + firstId + " was reported as confirmed in block " + first.getHeight() + " by the connected server,";
        }

        return references.size() + " transactions, the first being " + firstId + " in block " + first.getHeight()
                + ", were reported as confirmed by the connected server,";
    }

    @Subscribe
    public void silentPaymentsUnsubscribe(SilentPaymentsUnsubscribeEvent event) {
        if(isConnected()) {
            ElectrumServer.SilentPaymentsUnsubscribeService unsubscribeService = new ElectrumServer.SilentPaymentsUnsubscribeService(event.getScanAddress());
            unsubscribeService.setOnFailed(workerStateEvent -> {
                log.warn("Failed to unsubscribe silent payments for " + event.getScanAddress().getAddress(), workerStateEvent.getSource().getException());
            });
            unsubscribeService.start();
        }
    }
}
