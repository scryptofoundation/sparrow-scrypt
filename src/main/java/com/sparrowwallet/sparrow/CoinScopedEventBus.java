package com.sparrowwallet.sparrow;

import com.google.common.eventbus.AllowConcurrentEvents;
import com.google.common.eventbus.DeadEvent;
import com.google.common.eventbus.EventBus;
import com.google.common.eventbus.Subscribe;
import com.google.common.reflect.TypeToken;
import com.sparrowwallet.drongo.Coin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The app's event bus. It delivers as the Guava bus it extends does (on the posting thread, to subscribers in the order they registered,
 * those to an event's own class before those to what it extends, an event posted during a delivery after that delivery, an event with no
 * subscriber again as a DeadEvent), and adds one thing: a subscriber that is of one coin ({@link CoinScoped}) is handed each event inside
 * that coin's scope.
 *
 * With a connection per coin a wallet in a background tab is sent history, block and rate events on the application thread while another
 * coin's tab is in front. Its views word amounts, fiat values and addresses through {@code Coin.get()}, which outside a scope is the coin in
 * front, so they showed another coin's ticker, rate and address format. Scoping each handler here covers every view at once, including
 * what the library words (an address, a payment URI), which no argument passed by a view could reach.
 *
 * The scope is around one handler and no more. An event a handler posts is queued and delivered once the handler has returned, so its
 * subscribers are not run as that handler's coin, and a subscriber that is of no coin (the main window, the services) is told as the poster
 * stands, as before. Guava keeps its registry and dispatch to itself, so both are done here; CoinScopedEventBusTest runs the same
 * subscribers on a Guava bus and on this one and expects the same deliveries.
 */
public class CoinScopedEventBus extends EventBus {
    private static final Logger log = LoggerFactory.getLogger(CoinScopedEventBus.class);

    private final Map<Class<?>, CopyOnWriteArrayList<Handler>> handlers = new ConcurrentHashMap<>();

    //The classes of CoinScoped subscribers found with no coin at a delivery, each logged the first time
    private final Set<String> noCoinSubscribers = ConcurrentHashMap.newKeySet();

    private final ThreadLocal<Queue<Delivery>> queue = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Boolean> delivering = ThreadLocal.withInitial(() -> false);

    private static final Map<Class<?>, List<Method>> SUBSCRIBER_METHODS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, List<Class<?>>> EVENT_TYPES = new ConcurrentHashMap<>();

    /**
     * The classes of the views that were handed an event while they named no coin, which were then handed it as the poster stood. A view
     * is of no coin for a moment while it is being put together; one that stays so is a view the scoping does not reach.
     */
    public Set<String> getSubscribersHandedAnEventWithNoCoin() {
        return Set.copyOf(noCoinSubscribers);
    }

    @Override
    public void register(Object subscriber) {
        for(Map.Entry<Class<?>, List<Handler>> entry : handlersOf(subscriber).entrySet()) {
            handlers.computeIfAbsent(entry.getKey(), eventType -> new CopyOnWriteArrayList<>()).addAllAbsent(entry.getValue());
        }
    }

    @Override
    public void unregister(Object subscriber) {
        for(Map.Entry<Class<?>, List<Handler>> entry : handlersOf(subscriber).entrySet()) {
            CopyOnWriteArrayList<Handler> registered = handlers.get(entry.getKey());
            if(registered == null || !registered.removeAll(entry.getValue())) {
                throw new IllegalArgumentException("missing event subscriber for an annotated method. Is " + subscriber + " registered?");
            }
        }
    }

    @Override
    public void post(Object event) {
        //What is registered now is who is told: a subscriber added or removed while the event is delivered does not change that
        List<Handler> subscribed = new ArrayList<>();
        for(Class<?> eventType : eventTypesOf(event.getClass())) {
            CopyOnWriteArrayList<Handler> registered = handlers.get(eventType);
            if(registered != null) {
                subscribed.addAll(registered);
            }
        }

        if(!subscribed.isEmpty()) {
            deliver(new Delivery(event, subscribed.iterator()));
        } else if(!(event instanceof DeadEvent)) {
            post(new DeadEvent(this, event));
        }
    }

    //An event posted from inside a handler joins the thread's queue and is delivered once the deliveries before it are done, by the loop of
    //the post that began them. A handler has then returned before what it posted is delivered, and so has the scope it ran in
    private void deliver(Delivery delivery) {
        Queue<Delivery> queued = queue.get();
        queued.offer(delivery);

        if(!delivering.get()) {
            delivering.set(true);
            try {
                Delivery next;
                while((next = queued.poll()) != null) {
                    while(next.handlers.hasNext()) {
                        next.handlers.next().handle(next.event);
                    }
                }
            } finally {
                delivering.remove();
                queue.remove();
            }
        }
    }

    private Map<Class<?>, List<Handler>> handlersOf(Object subscriber) {
        Map<Class<?>, List<Handler>> byEventType = new LinkedHashMap<>();
        for(Method method : subscriberMethodsOf(subscriber.getClass())) {
            byEventType.computeIfAbsent(method.getParameterTypes()[0], eventType -> new ArrayList<>()).add(new Handler(subscriber, method, noCoinSubscribers));
        }

        return byEventType;
    }

    //The annotated methods of a class and of all it extends and implements. One that is overridden is taken once, as the first found going
    //up from the class itself, and invoking it runs the override whether or not the override repeats the annotation
    private static List<Method> subscriberMethodsOf(Class<?> subscriberClass) {
        return SUBSCRIBER_METHODS.computeIfAbsent(subscriberClass, clazz -> {
            Map<String, Method> methods = new LinkedHashMap<>();
            for(Class<?> type : TypeToken.of(clazz).getTypes().rawTypes()) {
                for(Method method : type.getDeclaredMethods()) {
                    if(method.isAnnotationPresent(Subscribe.class) && !method.isSynthetic()) {
                        Class<?>[] parameterTypes = method.getParameterTypes();
                        if(parameterTypes.length != 1) {
                            throw new IllegalArgumentException("Method " + method + " has @Subscribe annotation but has " + parameterTypes.length
                                    + " parameters. Subscriber methods must have exactly 1 parameter.");
                        }
                        if(parameterTypes[0].isPrimitive()) {
                            throw new IllegalArgumentException("@Subscribe method " + method + "'s parameter is " + parameterTypes[0].getName()
                                    + ". Subscriber methods cannot accept primitives.");
                        }
                        methods.putIfAbsent(method.getName() + Arrays.toString(parameterTypes), method);
                    }
                }
            }

            return List.copyOf(methods.values());
        });
    }

    //The class of an event and all it extends and implements, the class itself first: the order subscribers to each are told in
    private static List<Class<?>> eventTypesOf(Class<?> eventClass) {
        return EVENT_TYPES.computeIfAbsent(eventClass, clazz -> {
            Set<? extends Class<?>> types = TypeToken.of(clazz).getTypes().rawTypes();
            return List.copyOf(types);
        });
    }

    private record Delivery(Object event, Iterator<Handler> handlers) {
    }

    private static final class Handler {
        private final Object subscriber;
        private final Method method;
        private final boolean concurrent;
        private final Set<String> noCoinSubscribers;

        private Handler(Object subscriber, Method method, Set<String> noCoinSubscribers) {
            this.subscriber = subscriber;
            this.method = method;
            this.noCoinSubscribers = noCoinSubscribers;
            this.concurrent = method.isAnnotationPresent(AllowConcurrentEvents.class);
            try {
                method.setAccessible(true);
            } catch(RuntimeException e) {
                //A public method of an exported class can be invoked as it is
            }
        }

        private void handle(Object event) {
            try {
                if(concurrent) {
                    handleAsOwnCoin(event);
                } else {
                    //One thread at a time in a handler that has not said it allows more
                    synchronized(this) {
                        handleAsOwnCoin(event);
                    }
                }
            } catch(InvocationTargetException e) {
                if(e.getCause() instanceof Error error) {
                    throw error;
                }
                //Logged and gone on from: the subscribers after this one are still told
                log.error("Exception thrown by subscriber method " + method.getName() + "(" + method.getParameterTypes()[0].getName() + ") on subscriber "
                        + subscriber + " when dispatching event: " + event, e.getCause());
            }
        }

        private void handleAsOwnCoin(Object event) throws InvocationTargetException {
            Coin coin = null;
            if(subscriber instanceof CoinScoped scoped) {
                try {
                    coin = scoped.getEventCoin();
                } catch(RuntimeException e) {
                    //The event is still delivered, as the poster stands, and what stopped the view naming its coin is on record
                    log.error("Could not determine the coin of subscriber " + subscriber + " for event: " + event, e);
                }
            }
            if(coin == null) {
                if(subscriber instanceof CoinScoped && noCoinSubscribers.add(subscriber.getClass().getName())) {
                    log.warn("A view of " + subscriber.getClass().getName() + " named no coin when handed " + event.getClass().getSimpleName()
                            + ", and was handed it as the coin in front. Said once for this class.");
                }
                invoke(event);
                return;
            }

            Coin previous = Coin.beginScope(coin);
            try {
                invoke(event);
            } finally {
                Coin.endScope(previous);
            }
        }

        private void invoke(Object event) throws InvocationTargetException {
            try {
                method.invoke(subscriber, event);
            } catch(IllegalArgumentException e) {
                throw new Error("Method rejected target/argument: " + event, e);
            } catch(IllegalAccessException e) {
                throw new Error("Method became inaccessible: " + event, e);
            }
        }

        //The same handler of the same subscriber, whichever registration made it: what registering twice adds once and unregistering removes
        @Override
        public boolean equals(Object other) {
            return other instanceof Handler that && subscriber == that.subscriber && method.equals(that.method);
        }

        @Override
        public int hashCode() {
            return (31 + method.hashCode()) * 31 + System.identityHashCode(subscriber);
        }
    }
}
