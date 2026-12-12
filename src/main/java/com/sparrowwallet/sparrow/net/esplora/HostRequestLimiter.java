package com.sparrowwallet.sparrow.net.esplora;

import java.io.InterruptedIOException;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Holds the requests to one web (Esplora) server to a number at a time and a minimum spacing between their starts. There is one per host,
 * shared by every wallet and service that asks that host, since the public servers count requests by where they come from and not by who in
 * the app sent them. A server that has answered that it is limited is left alone by all of them for as long as it asked.
 * <p>
 * The limits of net/token/RateLimiter are counts in a second and in a minute, which let a burst through. These servers answer one request per
 * address, so what is held here is the spacing and the number in flight.
 * <p>
 * Every wait is made on the calling thread, which is a worker: nothing is handed to another thread, so the coin a thread is scoped to stays
 * with it. The application thread is never to call acquire().
 */
public final class HostRequestLimiter {
    //One host never sees more from the whole app than a single wallet loading on its own sent it before there was a limiter: about five
    //requests a second, two at a time. Before, each wallet of the coin loading at once added as much again
    public static final int MAX_CONCURRENT = 2;
    public static final long MIN_SPACING_MILLIS = 200;

    //How long requests to a host that has just failed after its retries get one attempt each. A history load carries on to the next address
    //after a failure, and would otherwise spend the retries on every one of them
    static final long FAILING_MILLIS = 30_000;

    /** Sleeps for the given nanoseconds; replaceable so tests do not wait. */
    interface Sleeper {
        void sleepNanos(long nanos) throws InterruptedException;
    }

    //A wait shorter than this is not worth telling anyone of
    static final long PAUSE_NOTICE_MILLIS = 3000;

    /** Told when a host has said it is limited and is being left alone, with the host and how long for. */
    public interface PauseListener {
        void paused(String host, long millis);
    }

    private static final Map<String, HostRequestLimiter> LIMITERS = new ConcurrentHashMap<>();

    //The app's, which says so in the status bar: a load stands still for as long as the host is left alone, and looks hung otherwise
    private static volatile PauseListener pauseListener;

    //The host and port this limiter is for, or null where it was made for a test
    private final String host;
    private final int maxConcurrent;
    private final long spacingNanos;
    private final LongSupplier nanoClock;
    private final Sleeper sleeper;

    private int inFlight;
    //The earliest the next request may start
    private long nextStartNanos;
    private boolean failing;
    private long failingUntilNanos;
    //Whether the host has ever said it is limited. Kept for as long as the app runs: a wallet then asks it of fewer addresses at a time, and
    //were this to lapse once the refusals stop, the wallet would ask of every address again and be refused again
    private volatile boolean limited;

    /** The limiter of the host of the given URL, the same one for every caller. A URL with no host is its own key. */
    public static HostRequestLimiter forUrl(String url) {
        return LIMITERS.computeIfAbsent(hostKey(url), HostRequestLimiter::new);
    }

    /** Sets who is told when a host is being left alone because it said it is limited, or null for nobody. */
    public static void setPauseListener(PauseListener listener) {
        pauseListener = listener;
    }

    //Host and port, so that two servers on one machine are held apart
    public static String hostKey(String url) {
        try {
            URI uri = URI.create(url);
            if(uri.getHost() != null) {
                return uri.getHost().toLowerCase(Locale.ROOT) + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
            }
        } catch(IllegalArgumentException e) {
            //Not a URL: held by its own text
        }

        return url == null ? "" : url;
    }

    HostRequestLimiter() {
        this((String)null);
    }

    HostRequestLimiter(String host) {
        this(host, MAX_CONCURRENT, MIN_SPACING_MILLIS, System::nanoTime, TimeUnit.NANOSECONDS::sleep);
    }

    HostRequestLimiter(int maxConcurrent, long spacingMillis, LongSupplier nanoClock, Sleeper sleeper) {
        this(null, maxConcurrent, spacingMillis, nanoClock, sleeper);
    }

    HostRequestLimiter(String host, int maxConcurrent, long spacingMillis, LongSupplier nanoClock, Sleeper sleeper) {
        this.host = host;
        this.maxConcurrent = maxConcurrent;
        this.spacingNanos = TimeUnit.MILLISECONDS.toNanos(spacingMillis);
        this.nanoClock = nanoClock;
        this.sleeper = sleeper;
        this.nextStartNanos = nanoClock.getAsLong();
    }

    /**
     * Blocks until a request to the host may start, and counts it as in flight until release(). The start time is taken under the lock and
     * waited for outside it, so requests start in the order they asked and a waiting one does not hold the others up.
     */
    public void acquire() throws InterruptedIOException {
        long delayNanos;
        synchronized(this) {
            while(inFlight >= maxConcurrent) {
                try {
                    wait();
                } catch(InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw interrupted(e);
                }
            }

            if(Thread.currentThread().isInterrupted()) {
                throw interrupted(null);
            }

            long now = nanoClock.getAsLong();
            long start = nextStartNanos - now > 0 ? nextStartNanos : now;
            nextStartNanos = start + spacingNanos;
            inFlight++;
            delayNanos = start - now;
        }

        if(delayNanos > 0) {
            try {
                sleeper.sleepNanos(delayNanos);
            } catch(InterruptedException e) {
                release();
                Thread.currentThread().interrupt();
                throw interrupted(e);
            }
        }
    }

    /** The request has been answered or has failed. Called once for each acquire() that returned. */
    public synchronized void release() {
        if(inFlight > 0) {
            inFlight--;
        }
        notifyAll();
    }

    /** No request to the host starts for the given time: the server has said it is limited, and that is so for every wallet asking it. */
    public void pause(long millis) {
        limited = true;
        synchronized(this) {
            long until = nanoClock.getAsLong() + TimeUnit.MILLISECONDS.toNanos(millis);
            if(until - nextStartNanos > 0) {
                nextStartNanos = until;
            }
        }

        //Outside the lock: what the listener does is not this limiter's to wait for
        PauseListener listener = pauseListener;
        if(listener != null && host != null && millis >= PAUSE_NOTICE_MILLIS) {
            listener.paused(host, millis);
        }
    }

    /** Whether the host has said, at any time since the app started, that it is limited. */
    public boolean isLimited() {
        return limited;
    }

    /** A request to the host has failed after its retries. For a while the others get one attempt each. */
    public synchronized void failing() {
        failing = true;
        failingUntilNanos = nanoClock.getAsLong() + TimeUnit.MILLISECONDS.toNanos(FAILING_MILLIS);
    }

    /** The host has answered a request, so the next one that fails is retried again. */
    public synchronized void answering() {
        failing = false;
    }

    public synchronized boolean isFailing() {
        if(failing && failingUntilNanos - nanoClock.getAsLong() <= 0) {
            failing = false;
        }

        return failing;
    }

    private static InterruptedIOException interrupted(InterruptedException cause) {
        InterruptedIOException e = new InterruptedIOException("Interrupted waiting to contact the server");
        if(cause != null) {
            e.initCause(cause);
        }
        return e;
    }
}
