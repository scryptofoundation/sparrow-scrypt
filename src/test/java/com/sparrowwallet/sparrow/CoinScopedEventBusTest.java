package com.sparrowwallet.sparrow;

import com.google.common.eventbus.AllowConcurrentEvents;
import com.google.common.eventbus.DeadEvent;
import com.google.common.eventbus.EventBus;
import com.google.common.eventbus.Subscribe;
import com.sparrowwallet.drongo.Coin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * The app's event bus hands each event to a wallet's views as that wallet's coin. With a connection per coin a wallet in a background tab
 * receives history, block and rate events while another coin's tab is in front, and a view that then worded an amount, a fiat value or an
 * address as the coin in front showed the wrong coin's. In every other respect the bus delivers as the Guava bus it replaces does, which
 * the second half of this class holds it to by running the same subscribers on both.
 */
public class CoinScopedEventBusTest {
    private Coin coinInFront;

    @BeforeEach
    public void putJunkcoinInFront() {
        coinInFront = Coin.getGlobal();
        Coin.set(Coin.JUNKCOIN);
    }

    @AfterEach
    public void putTheCoinBack() {
        Coin.set(coinInFront);
    }

    public static class BalanceChanged {
    }

    public static class NoticeRaised {
    }

    /** A view of one wallet, as a wallet tab's controllers are */
    public static class WalletView implements CoinScoped {
        private final Coin coin;
        private final List<Coin> handledAs = new ArrayList<>();
        private Consumer<BalanceChanged> then = event -> {};

        public WalletView(Coin coin) {
            this.coin = coin;
        }

        @Override
        public Coin getEventCoin() {
            return coin;
        }

        @Subscribe
        public void balanceChanged(BalanceChanged event) {
            handledAs.add(Coin.get());
            then.accept(event);
        }
    }

    /** A subscriber that is of no one coin, as the main window is */
    public static class MainWindow {
        private final List<Coin> handledAs = new ArrayList<>();
        private final List<Coin> noticesHandledAs = new ArrayList<>();

        @Subscribe
        public void balanceChanged(BalanceChanged event) {
            handledAs.add(Coin.get());
        }

        @Subscribe
        public void noticeRaised(NoticeRaised event) {
            noticesHandledAs.add(Coin.get());
        }
    }

    @Test
    public void aWalletViewHandlesAnEventAsItsOwnCoinWhileAnotherCoinIsInFront() {
        EventBus bus = new CoinScopedEventBus();
        WalletView pepecoinView = new WalletView(Coin.PEPECOIN);
        WalletView luckycoinView = new WalletView(Coin.LUCKYCOIN);
        bus.register(pepecoinView);
        bus.register(luckycoinView);

        bus.post(new BalanceChanged());

        Assertions.assertEquals(List.of(Coin.PEPECOIN), pepecoinView.handledAs);
        Assertions.assertEquals(List.of(Coin.LUCKYCOIN), luckycoinView.handledAs);
        Assertions.assertNull(Coin.getScoped(), "the thread is left as it was found");
        Assertions.assertEquals(Coin.JUNKCOIN, Coin.getGlobal(), "the coin in front is not changed");
    }

    @Test
    public void aSubscriberOfNoCoinHandlesAnEventAsThePosterStands() {
        EventBus bus = new CoinScopedEventBus();
        WalletView pepecoinView = new WalletView(Coin.PEPECOIN);
        MainWindow mainWindow = new MainWindow();
        bus.register(pepecoinView);
        bus.register(mainWindow);

        bus.post(new BalanceChanged());
        Coin previous = Coin.beginScope(Coin.DOGECOIN);
        try {
            bus.post(new BalanceChanged());
            Assertions.assertEquals(Coin.DOGECOIN, Coin.getScoped(), "the poster's own scope is put back after a wallet view's");
        } finally {
            Coin.endScope(previous);
        }

        //After the wallet view each time, which must not leave its coin behind for the next subscriber
        Assertions.assertEquals(List.of(Coin.JUNKCOIN, Coin.DOGECOIN), mainWindow.handledAs);
        Assertions.assertEquals(List.of(Coin.PEPECOIN, Coin.PEPECOIN), pepecoinView.handledAs);
    }

    @Test
    public void anEventPostedByAWalletViewIsHandledOutsideThatViewsCoin() {
        EventBus bus = new CoinScopedEventBus();
        WalletView pepecoinView = new WalletView(Coin.PEPECOIN);
        MainWindow mainWindow = new MainWindow();
        pepecoinView.then = event -> bus.post(new NoticeRaised());
        bus.register(pepecoinView);
        bus.register(mainWindow);

        bus.post(new BalanceChanged());

        //The main window is told as the coin in front: a wallet view that posts does not make the whole app run as its coin
        Assertions.assertEquals(List.of(Coin.JUNKCOIN), mainWindow.noticesHandledAs);
    }

    @Test
    public void aWalletViewWithNoCoinYetHandlesAnEventAsThePosterStands() {
        EventBus bus = new CoinScopedEventBus();
        WalletView unset = new WalletView(null);
        bus.register(unset);

        bus.post(new BalanceChanged());

        Assertions.assertEquals(List.of(Coin.JUNKCOIN), unset.handledAs);
    }

    @Test
    public void aViewHandedAnEventWhileItHasNoCoinIsKeptOnRecord() {
        //A view that never names its coin is handed every event as the coin in front, which is the fault the scoping is there to end. The
        //bus keeps the classes it found so, and logs each once, so that a run of the app shows any view the scoping does not reach
        CoinScopedEventBus bus = new CoinScopedEventBus();
        bus.register(new WalletView(Coin.PEPECOIN));
        bus.register(new MainWindow());
        bus.post(new BalanceChanged());
        Assertions.assertEquals(java.util.Set.of(), bus.getSubscribersHandedAnEventWithNoCoin(), "neither a view with a coin nor a subscriber of no coin is one");

        bus.register(new WalletView(null));
        bus.post(new BalanceChanged());
        bus.post(new BalanceChanged());
        Assertions.assertEquals(java.util.Set.of(WalletView.class.getName()), bus.getSubscribersHandedAnEventWithNoCoin());
    }

    @Test
    public void aWalletViewThatThrowsStillLeavesTheThreadAsItWas() {
        EventBus bus = new CoinScopedEventBus();
        WalletView pepecoinView = new WalletView(Coin.PEPECOIN);
        MainWindow mainWindow = new MainWindow();
        pepecoinView.then = event -> {
            throw new IllegalStateException("thrown by the test");
        };
        bus.register(pepecoinView);
        bus.register(mainWindow);

        bus.post(new BalanceChanged());

        Assertions.assertNull(Coin.getScoped());
        Assertions.assertEquals(List.of(Coin.JUNKCOIN), mainWindow.handledAs, "the subscribers after it are still told");
    }

    //What follows runs the same subscribers on the Guava bus and on the app's, and expects the same deliveries in the same order

    public static class Event {
        private final String name;

        public Event(String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public interface Marked {
    }

    public static class SpecialEvent extends Event implements Marked {
        public SpecialEvent(String name) {
            super(name);
        }
    }

    public static class Recorder {
        protected final List<String> log;
        protected final String name;

        public Recorder(List<String> log, String name) {
            this.log = log;
            this.name = name;
        }
    }

    public static class EventSubscriber extends Recorder {
        public EventSubscriber(List<String> log, String name) {
            super(log, name);
        }

        @Subscribe
        public void event(Event event) {
            log.add(name + " event " + event);
        }
    }

    public static class SpecialSubscriber extends Recorder {
        public SpecialSubscriber(List<String> log, String name) {
            super(log, name);
        }

        @Subscribe
        public void special(SpecialEvent event) {
            log.add(name + " special " + event);
        }
    }

    public static class MarkedSubscriber extends Recorder {
        public MarkedSubscriber(List<String> log, String name) {
            super(log, name);
        }

        @Subscribe
        public void marked(Marked event) {
            log.add(name + " marked " + event);
        }
    }

    public static class AnythingSubscriber extends Recorder {
        public AnythingSubscriber(List<String> log, String name) {
            super(log, name);
        }

        @Subscribe
        public void anything(Object event) {
            log.add(name + " anything " + (event instanceof DeadEvent dead ? "dead " + dead.getEvent() : event));
        }
    }

    public static class DeadSubscriber extends Recorder {
        public DeadSubscriber(List<String> log, String name) {
            super(log, name);
        }

        @Subscribe
        public void dead(DeadEvent event) {
            log.add(name + " dead " + event.getEvent());
        }
    }

    /** Its handler is declared in the class above it and overridden here without the annotation, which still subscribes it */
    public static class OverridingSubscriber extends EventSubscriber {
        public OverridingSubscriber(List<String> log, String name) {
            super(log, name);
        }

        @Override
        public void event(Event event) {
            log.add(name + " overridden " + event);
        }
    }

    public static class RepostingSubscriber extends Recorder {
        private final EventBus bus;

        public RepostingSubscriber(List<String> log, String name, EventBus bus) {
            super(log, name);
            this.bus = bus;
        }

        @Subscribe
        public void event(Event event) {
            log.add(name + " begins " + event);
            if(event.toString().length() < 3) {
                bus.post(new Event(event + "+"));
            }
            log.add(name + " ends " + event);
        }
    }

    public static class ThrowingSubscriber extends Recorder {
        public ThrowingSubscriber(List<String> log, String name) {
            super(log, name);
        }

        @Subscribe
        public void event(Event event) {
            log.add(name + " throws on " + event);
            throw new IllegalStateException("thrown by the test");
        }
    }

    private interface Scenario {
        void run(EventBus bus, List<String> log);
    }

    private static void assertSameAsGuava(Scenario scenario) {
        List<String> guava = new ArrayList<>();
        scenario.run(new EventBus(), guava);
        List<String> ours = new ArrayList<>();
        scenario.run(new CoinScopedEventBus(), ours);
        Assertions.assertFalse(guava.isEmpty(), "the scenario delivers nothing");
        Assertions.assertEquals(guava, ours);
    }

    @Test
    public void subscribersAreToldInTheOrderTheyRegistered() {
        assertSameAsGuava((bus, log) -> {
            bus.register(new EventSubscriber(log, "first"));
            bus.register(new EventSubscriber(log, "second"));
            bus.register(new EventSubscriber(log, "third"));
            bus.post(new Event("a"));
            bus.post(new Event("b"));
        });
    }

    @Test
    public void subscribersToTheClassOfAnEventAreToldBeforeThoseToWhatItExtends() {
        assertSameAsGuava((bus, log) -> {
            //Registered against the order they are told in
            bus.register(new AnythingSubscriber(log, "anything"));
            bus.register(new MarkedSubscriber(log, "marked"));
            bus.register(new EventSubscriber(log, "event"));
            bus.register(new SpecialSubscriber(log, "special"));
            bus.post(new SpecialEvent("s"));
            bus.post(new Event("e"));
        });
    }

    @Test
    public void anEventPostedWhileOneIsBeingDeliveredWaitsItsTurn() {
        assertSameAsGuava((bus, log) -> {
            bus.register(new RepostingSubscriber(log, "reposter", bus));
            bus.register(new EventSubscriber(log, "listener"));
            bus.post(new Event("a"));
        });
    }

    @Test
    public void anEventNobodySubscribesToIsPostedAgainAsADeadEvent() {
        assertSameAsGuava((bus, log) -> {
            bus.register(new DeadSubscriber(log, "dead"));
            bus.register(new SpecialSubscriber(log, "special"));
            bus.post(new Event("unheard"));
            bus.post("a string nobody subscribes to");
            bus.post(new SpecialEvent("heard"));
        });
    }

    @Test
    public void aSubscriberThatThrowsDoesNotStopTheOthers() {
        assertSameAsGuava((bus, log) -> {
            bus.register(new EventSubscriber(log, "before"));
            bus.register(new ThrowingSubscriber(log, "thrower"));
            bus.register(new EventSubscriber(log, "after"));
            bus.post(new Event("a"));
        });
    }

    @Test
    public void aHandlerOverriddenWithoutTheAnnotationIsStillSubscribedOnce() {
        assertSameAsGuava((bus, log) -> {
            bus.register(new OverridingSubscriber(log, "overriding"));
            bus.post(new Event("a"));
        });
    }

    @Test
    public void aSubscriberRegisteredTwiceIsToldOnceAndOneUnregisteredIsNotTold() {
        assertSameAsGuava((bus, log) -> {
            EventSubscriber twice = new EventSubscriber(log, "twice");
            EventSubscriber gone = new EventSubscriber(log, "gone");
            bus.register(twice);
            bus.register(gone);
            bus.register(twice);
            bus.post(new Event("a"));
            bus.unregister(gone);
            bus.post(new Event("b"));
            bus.unregister(twice);
            bus.post(new Event("c"));
            log.add("done");
        });
    }

    @Test
    public void unregisteringWhatWasNeverRegisteredIsRefusedAsGuavaRefusesIt() {
        List<String> log = new ArrayList<>();
        for(EventBus bus : List.of(new EventBus(), new CoinScopedEventBus())) {
            Assertions.assertThrows(IllegalArgumentException.class, () -> bus.unregister(new EventSubscriber(log, "never")), bus.getClass().getSimpleName());
        }
    }

    @Test
    public void aSubscriberRemovedWhileAnEventIsBeingDeliveredIsStillToldOfThatEvent() {
        assertSameAsGuava((bus, log) -> {
            EventSubscriber later = new EventSubscriber(log, "later");
            Object remover = new Object() {
                @Subscribe
                public void event(Event event) {
                    log.add("remover " + event);
                    if(event.toString().equals("a")) {
                        bus.unregister(later);
                        bus.register(new EventSubscriber(log, "added"));
                    }
                }
            };
            bus.register(remover);
            bus.register(later);
            bus.post(new Event("a"));
            bus.post(new Event("b"));
        });
    }

    public static class SlowSubscriber {
        private final AtomicInteger inside = new AtomicInteger();
        private final AtomicInteger mostInside = new AtomicInteger();
        private final CountDownLatch entered = new CountDownLatch(1);

        @Subscribe
        public void event(Event event) throws InterruptedException {
            mostInside.accumulateAndGet(inside.incrementAndGet(), Math::max);
            entered.countDown();
            Thread.sleep(150);
            inside.decrementAndGet();
        }
    }

    public static class ConcurrentSubscriber extends SlowSubscriber {
        @Override
        @Subscribe
        @AllowConcurrentEvents
        public void event(Event event) throws InterruptedException {
            super.event(event);
        }
    }

    private static int mostAtOnce(EventBus bus, SlowSubscriber subscriber) throws InterruptedException {
        bus.register(subscriber);
        List<Thread> threads = new ArrayList<>();
        for(int i = 0; i < 2; i++) {
            Thread thread = new Thread(() -> bus.post(new Event("t")));
            threads.add(thread);
            thread.start();
            Assertions.assertTrue(subscriber.entered.await(5, TimeUnit.SECONDS));
        }
        for(Thread thread : threads) {
            thread.join(5000);
        }
        return subscriber.mostInside.get();
    }

    @Test
    public void aHandlerIsNotRunByTwoThreadsAtOnceUnlessItAllowsIt() throws InterruptedException {
        Assertions.assertEquals(1, mostAtOnce(new EventBus(), new SlowSubscriber()));
        Assertions.assertEquals(1, mostAtOnce(new CoinScopedEventBus(), new SlowSubscriber()));
        Assertions.assertEquals(2, mostAtOnce(new EventBus(), new ConcurrentSubscriber()));
        Assertions.assertEquals(2, mostAtOnce(new CoinScopedEventBus(), new ConcurrentSubscriber()));
    }

    @Test
    public void theAppsBusIsTheOneThatScopes() {
        Assertions.assertInstanceOf(CoinScopedEventBus.class, EventManager.get());
    }
}
