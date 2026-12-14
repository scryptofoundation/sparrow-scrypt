package com.sparrowwallet.sparrow.wallet;

import com.google.common.eventbus.EventBus;
import com.google.common.eventbus.Subscribe;
import com.sparrowwallet.drongo.BitcoinUnit;
import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.address.P2PKHAddress;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.CoinScoped;
import com.sparrowwallet.sparrow.CoinScopedEventBus;
import com.sparrowwallet.sparrow.event.NewWalletTransactionsEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The views of a wallet and of a transaction handle the app's events as their own coin. A wallet in a background tab is sent events while
 * another coin's tab is in front, and what its views word then (an amount's ticker, a fiat value's rate, an address) must be its own coin's.
 */
public class CoinScopedViewsTest {
    private Coin coinInFront;

    @BeforeEach
    public void putJunkcoinInFront() {
        Network.set(Network.MAINNET);
        coinInFront = Coin.getGlobal();
        Coin.set(Coin.JUNKCOIN);
    }

    @AfterEach
    public void putTheCoinBack() {
        Coin.set(coinInFront);
        Network.set(null);
    }

    public static class BalanceChanged {
    }

    private static Wallet walletOf(Coin coin) {
        Wallet wallet = new Wallet(coin.getName() + " wallet");
        wallet.setCoin(coin);
        return wallet;
    }

    //A ticker and an address as they are worded for the coin a thread stands as: what a view shows of an amount and of where to pay
    private static String worded() {
        return BitcoinUnit.BTC.getLabel() + " " + new P2PKHAddress(new byte[20]);
    }

    private static String wordedAs(Coin coin) {
        Coin previous = Coin.beginScope(coin);
        try {
            return worded();
        } finally {
            Coin.endScope(previous);
        }
    }

    /** A wallet view as the app's are made: a controller given its wallet's form, which words what it shows when an event arrives */
    private static class BalanceView extends WalletFormController {
        private final List<String> worded = new ArrayList<>();

        @Override
        public void initializeView() {
        }

        @Subscribe
        public void balanceChanged(BalanceChanged event) {
            worded.add(worded());
        }
    }

    private static BalanceView viewOf(Coin coin) {
        BalanceView view = new BalanceView();
        view.walletForm = new WalletForm(null, walletOf(coin));
        return view;
    }

    @Test
    public void aWalletViewIsOfItsWalletsCoin() {
        Assertions.assertNull(new BalanceView().getEventCoin(), "a view not yet given its wallet is of no coin");
        Assertions.assertEquals(Coin.PEPECOIN, viewOf(Coin.PEPECOIN).getEventCoin());
        Assertions.assertEquals(Coin.LITECOIN, viewOf(Coin.LITECOIN).getEventCoin());
    }

    @Test
    public void aPaymentRowOfTheSendTabIsOfItsSendTabsWalletsCoin() {
        //A payment row is never given a wallet form of its own: it reaches its wallet through the Send tab it sits in
        PaymentController payment = new PaymentController();
        Assertions.assertNull(payment.getEventCoin(), "a row not yet placed in a Send tab is of no coin");

        SendController send = new SendController();
        payment.setSendController(send);
        Assertions.assertNull(payment.getEventCoin(), "nor is one whose Send tab has no wallet yet");

        send.walletForm = new WalletForm(null, walletOf(Coin.PEPECOIN));
        Assertions.assertEquals(Coin.PEPECOIN, payment.getEventCoin());
    }

    @Test
    public void aBackgroundWalletViewWordsATickerAndAnAddressAsItsOwnCoin() {
        //The three are worded differently, or the comparison below would show nothing
        Assertions.assertEquals(3, Set.of(wordedAs(Coin.PEPECOIN), wordedAs(Coin.DOGECOIN), worded()).size());
        Assertions.assertTrue(wordedAs(Coin.PEPECOIN).startsWith("PEP "));

        EventBus bus = new CoinScopedEventBus();
        BalanceView pepecoinView = viewOf(Coin.PEPECOIN);
        BalanceView dogecoinView = viewOf(Coin.DOGECOIN);
        bus.register(pepecoinView);
        bus.register(dogecoinView);

        //Junkcoin is in front
        bus.post(new BalanceChanged());

        Assertions.assertEquals(List.of(wordedAs(Coin.PEPECOIN)), pepecoinView.worded);
        Assertions.assertEquals(List.of(wordedAs(Coin.DOGECOIN)), dogecoinView.worded);
    }

    @Test
    public void workHandedToAViewOutsideTheBusIsRunAsItsWalletsCoin() {
        //A service's call back reaches a view directly, not through the bus, which scopes only what it delivers
        BalanceView pepecoinView = viewOf(Coin.PEPECOIN);
        List<Coin> ranAs = new ArrayList<>();
        pepecoinView.asWalletCoin(() -> ranAs.add(Coin.get()));
        Assertions.assertEquals(List.of(Coin.PEPECOIN), ranAs);
        Assertions.assertNull(Coin.getScoped(), "the thread is left as it was found");

        //A view with no wallet yet runs it as the caller stands
        new BalanceView().asWalletCoin(() -> ranAs.add(Coin.get()));
        Assertions.assertEquals(List.of(Coin.PEPECOIN, Coin.JUNKCOIN), ranAs);
    }

    @Test
    public void workRunAsACoinThatThrowsStillLeavesTheThreadAsItWas() {
        Assertions.assertThrows(IllegalStateException.class, () -> CoinScoped.inScope(Coin.PEPECOIN, () -> {
            throw new IllegalStateException("thrown by the test, as " + Coin.get());
        }));
        Assertions.assertNull(Coin.getScoped());
    }

    @Test
    public void aNewTransactionNoticeIsWordedInItsWalletsCoin() {
        //The notice is shown by the main window, which is of no coin, for a wallet that may be in a background tab
        NewWalletTransactionsEvent pepecoinEvent = new NewWalletTransactionsEvent(walletOf(Coin.PEPECOIN), List.of());
        Assertions.assertEquals("5 PEP", pepecoinEvent.getValueAsText(500_000_000L));

        NewWalletTransactionsEvent litecoinEvent = new NewWalletTransactionsEvent(walletOf(Coin.LITECOIN), List.of());
        Assertions.assertEquals("2,355 lits", litecoinEvent.getValueAsText(2_355L));
    }

    //Subscribers in these packages that are left to handle events as the poster stands, each for the reason given
    private static final Set<String> NOT_SCOPED = Set.of(
            //The wallet's model, not a view: it reads and starts its history under its wallet's coin itself, and what it posts reaches the views
            //through the bus, each inside its own scope
            "com.sparrowwallet.sparrow.wallet.WalletForm",
            "com.sparrowwallet.sparrow.wallet.SettingsWalletForm");

    @Test
    public void everyViewOfAWalletOrATransactionThatSubscribesIsOfACoin() throws IOException, ClassNotFoundException {
        Path sources = Path.of("src", "main", "java", "com", "sparrowwallet", "sparrow");
        Assertions.assertTrue(Files.isDirectory(sources), "run from the project folder: " + sources.toAbsolutePath());
        List<String> problems = new ArrayList<>();
        int subscribers = 0;
        for(String packageName : List.of("wallet", "transaction")) {
            try(Stream<Path> files = Files.list(sources.resolve(packageName))) {
                for(Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                    String className = "com.sparrowwallet.sparrow." + packageName + "." + file.getFileName().toString().replace(".java", "");
                    //Not initialised: only its methods are read
                    Class<?> clazz = Class.forName(className, false, getClass().getClassLoader());
                    if(clazz.isInterface() || !subscribes(clazz)) {
                        continue;
                    }
                    subscribers++;
                    boolean scoped = CoinScoped.class.isAssignableFrom(clazz);
                    if(!scoped && !NOT_SCOPED.contains(className)) {
                        problems.add(className + " subscribes to events and is of no coin");
                    }
                    if(scoped && NOT_SCOPED.contains(className)) {
                        problems.add(className + " is of a coin and is listed as left alone");
                    }
                }
            }
        }

        Assertions.assertEquals(List.of(), problems);
        Assertions.assertTrue(subscribers > 15, "only " + subscribers + " subscribers found: the scan is not reading the source folders");
    }

    private static boolean subscribes(Class<?> clazz) {
        for(Class<?> type = clazz; type != null; type = type.getSuperclass()) {
            for(Method method : type.getDeclaredMethods()) {
                if(method.isAnnotationPresent(Subscribe.class) && !Modifier.isStatic(method.getModifiers())) {
                    return true;
                }
            }
        }

        return false;
    }

    @Test
    public void whatIsRunOutsideAnyScopeStandsAsTheCoinInFrontAndTheScopeIsPutBack() {
        Coin previous = Coin.beginScope(Coin.PEPECOIN);
        try {
            Assertions.assertEquals(Coin.PEPECOIN, Coin.get());
            //A dialog a view opens waits in a loop of its own that serves the whole window, which must not then run as that view's coin
            Assertions.assertEquals(Coin.JUNKCOIN, CoinScoped.outsideScope(Coin::get));
            Assertions.assertEquals(Coin.PEPECOIN, Coin.get());
        } finally {
            Coin.endScope(previous);
        }

        Assertions.assertEquals(Coin.JUNKCOIN, CoinScoped.outsideScope(Coin::get));
        Assertions.assertNull(Coin.getScoped());
    }
}
