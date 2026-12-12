package com.sparrowwallet.sparrow.net.esplora;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.InterruptedIOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The limiter of one web server: a minimum spacing between the starts of requests, a number in flight at once, and a hold on the whole host
 * after the server has said it is limited. Each host has its own, so a busy or limited server of one coin does not slow another coin's.
 */
public class HostRequestLimiterTest {
    //A clock that only moves when the limiter sleeps, so that no test waits
    private final AtomicLong now = new AtomicLong(1_000_000);
    private final AtomicLong slept = new AtomicLong();

    private HostRequestLimiter limiter(int maxConcurrent, long spacingMillis) {
        return new HostRequestLimiter(maxConcurrent, spacingMillis, now::get, nanos -> {
            slept.addAndGet(nanos);
            now.addAndGet(nanos);
        });
    }

    @Test
    public void requestsToOneHostStartNoCloserThanTheSpacing() throws InterruptedIOException {
        HostRequestLimiter limiter = limiter(2, 200);

        limiter.acquire();
        limiter.release();
        Assertions.assertEquals(0, slept.get(), "the first request starts at once");

        limiter.acquire();
        limiter.release();
        Assertions.assertEquals(TimeUnit.MILLISECONDS.toNanos(200), slept.get());

        limiter.acquire();
        limiter.release();
        Assertions.assertEquals(TimeUnit.MILLISECONDS.toNanos(400), slept.get());
    }

    @Test
    public void aRequestAfterAQuietSpellStartsAtOnce() throws InterruptedIOException {
        HostRequestLimiter limiter = limiter(2, 200);
        limiter.acquire();
        limiter.release();

        now.addAndGet(TimeUnit.SECONDS.toNanos(5));
        limiter.acquire();
        limiter.release();
        Assertions.assertEquals(0, slept.get());
    }

    @Test
    public void noMoreThanTheCapAreInFlightAtOnce() throws Exception {
        HostRequestLimiter limiter = limiter(2, 0);
        limiter.acquire();
        limiter.acquire();

        CountDownLatch third = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(() -> {
            try {
                limiter.acquire();
                third.countDown();
            } catch(Throwable e) {
                failure.set(e);
            }
        });
        thread.setDaemon(true);
        thread.start();

        Assertions.assertFalse(third.await(200, TimeUnit.MILLISECONDS), "the third request waits while two are in flight");

        limiter.release();
        Assertions.assertTrue(third.await(5, TimeUnit.SECONDS), "and starts when one of them is done");
        Assertions.assertNull(failure.get());
    }

    @Test
    public void aWaitingRequestStopsWhenItsThreadIsInterrupted() throws Exception {
        HostRequestLimiter limiter = limiter(1, 0);
        limiter.acquire();

        CountDownLatch stopped = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try {
                limiter.acquire();
            } catch(InterruptedIOException e) {
                stopped.countDown();
            }
        });
        thread.setDaemon(true);
        thread.start();
        thread.interrupt();

        Assertions.assertTrue(stopped.await(5, TimeUnit.SECONDS));
    }

    @Test
    public void aLimitedHostIsLeftAloneForAsLongAsItAsked() throws InterruptedIOException {
        HostRequestLimiter limiter = limiter(2, 200);
        limiter.acquire();
        limiter.release();

        limiter.pause(7000);
        limiter.acquire();
        limiter.release();
        Assertions.assertEquals(TimeUnit.SECONDS.toNanos(7), slept.get());
    }

    @Test
    public void eachHostHasItsOwnLimiter() throws InterruptedIOException {
        Assertions.assertSame(HostRequestLimiter.forUrl("https://peppool.space/api"), HostRequestLimiter.forUrl("https://PEPPOOL.space/api/blocks/tip/height"));
        Assertions.assertNotSame(HostRequestLimiter.forUrl("https://peppool.space/api"), HostRequestLimiter.forUrl("https://luckyscan.org/api"));
        //Two servers on one machine are two hosts
        Assertions.assertNotSame(HostRequestLimiter.forUrl("http://127.0.0.1:3001"), HostRequestLimiter.forUrl("http://127.0.0.1:3002"));
        Assertions.assertEquals("api.nintondo.io", HostRequestLimiter.hostKey("https://api.nintondo.io"));
        Assertions.assertEquals("127.0.0.1:3001", HostRequestLimiter.hostKey("http://127.0.0.1:3001/tx"));
    }

    @Test
    public void aLimitedOrBusyHostDoesNotHoldUpAnother() throws InterruptedIOException {
        HostRequestLimiter limited = limiter(1, 200);
        HostRequestLimiter other = limiter(1, 200);

        limited.acquire();
        limited.pause(60_000);
        limited.failing();

        //The other host's request starts at once, though the first has one in flight, is paused and is failing
        other.acquire();
        other.release();
        Assertions.assertEquals(0, slept.get());
        Assertions.assertFalse(other.isFailing());
    }

    @Test
    public void aHostIsFailingForAWhileOrUntilItAnswers() {
        HostRequestLimiter limiter = limiter(2, 200);
        Assertions.assertFalse(limiter.isFailing());

        limiter.failing();
        Assertions.assertTrue(limiter.isFailing());
        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(HostRequestLimiter.FAILING_MILLIS - 1));
        Assertions.assertTrue(limiter.isFailing());
        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(1));
        Assertions.assertFalse(limiter.isFailing());

        limiter.failing();
        limiter.answering();
        Assertions.assertFalse(limiter.isFailing());
    }

    @Test
    public void aHostThatHasSaidItIsLimitedIsKnownAsLimitedFromThenOn() {
        HostRequestLimiter limiter = limiter(2, 200);
        Assertions.assertFalse(limiter.isLimited());

        limiter.pause(1000);
        Assertions.assertTrue(limiter.isLimited());

        //Long after the wait is over, and after it has answered: a wallet goes on asking it of fewer addresses, or it would be refused again
        now.addAndGet(TimeUnit.HOURS.toNanos(1));
        limiter.answering();
        Assertions.assertTrue(limiter.isLimited());
    }

    @Test
    public void theAppIsToldWhenAHostIsLeftAlone() {
        AtomicReference<String> told = new AtomicReference<>();
        HostRequestLimiter.setPauseListener((host, millis) -> told.set(host + " " + millis));
        try {
            HostRequestLimiter limiter = new HostRequestLimiter("peppool.space", 2, 200, now::get, nanos -> now.addAndGet(nanos));

            //A wait too short to be worth a word
            limiter.pause(HostRequestLimiter.PAUSE_NOTICE_MILLIS - 1);
            Assertions.assertNull(told.get());

            limiter.pause(55_000);
            Assertions.assertEquals("peppool.space 55000", told.get());
        } finally {
            HostRequestLimiter.setPauseListener(null);
        }
    }
}
