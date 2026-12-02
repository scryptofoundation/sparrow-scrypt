package com.sparrowwallet.sparrow.mweb;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.address.Address;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

/**
 * mwebd's answers arrive on a gRPC thread, which has no coin of its own. In the unified app such a thread may not ask for
 * the focused coin, so reading an incoming coin's address there threw, and a private wallet never took in its coins.
 */
public class MwebStreamSupervisorTest {
    private static final String MWEB_ADDRESS = "ltcmweb1qq2hjp6w6rk59ydxnzdmsksx8lllenadg32xfcj2rr2m92g9rf744kqsjdepj0nvknww4zqv8sj9vzvypkwt79as4sfmznfpkxe4wylvq4vql9yfz";

    @BeforeEach
    public void strictScoping() {
        Network.set(Network.MAINNET);
        Coin.setForegroundThread(Thread.currentThread());
        Coin.setStrictScoping(true);
    }

    @AfterEach
    public void lenientScoping() {
        Coin.setStrictScoping(false);
        Coin.setForegroundThread(null);
    }

    /** What the thread the answers arrive on does: no coin scope, and it is not the UI thread. */
    private static <T> T onAThreadWithNoCoin(Callable<T> work) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Coin> left = new AtomicReference<>();
        Thread thread = new Thread(() -> {
            try {
                result.set(work.call());
            } catch(Throwable t) {
                failure.set(t);
            }
            left.set(Coin.getScoped());
        }, "grpc-like");
        thread.start();
        thread.join();
        Assertions.assertNull(left.get(), "no scope may be left behind on the thread");
        if(failure.get() instanceof Exception e) {
            throw e;
        } else if(failure.get() != null) {
            throw new AssertionError(failure.get());
        }
        return result.get();
    }

    @Test
    public void anIncomingCoinsAddressIsReadOnAThreadWithNoCoin() throws Exception {
        //The premise: read without a scope, the address cannot even be parsed there
        Assertions.assertThrows(IllegalStateException.class, () -> onAThreadWithNoCoin(() -> Address.fromString(MWEB_ADDRESS)));

        Address address = onAThreadWithNoCoin(() -> MwebStreamSupervisor.readAddress(Coin.LITECOIN, MWEB_ADDRESS));
        Assertions.assertEquals(MWEB_ADDRESS, address.toString());
    }

    @Test
    public void anAddressOfAnotherChainIsStillRefused() {
        Assertions.assertThrows(com.sparrowwallet.drongo.address.InvalidAddressException.class,
                () -> onAThreadWithNoCoin(() -> MwebStreamSupervisor.readAddress(Coin.LITECOIN, "not an address")));
    }
}
