package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.event.WalletHistoryFailedEvent;
import com.sparrowwallet.sparrow.event.WalletHistoryFinishedEvent;
import com.sparrowwallet.sparrow.event.WalletHistoryStatusEvent;
import com.sparrowwallet.sparrow.event.WalletHistoryWaitingEvent;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * With a Bellscoin and a Junkcoin wallet open, switching tabs while the Bellscoin wallet loaded showed "Connected to
 * Junkcoin, not Bellscoin" as an error and moved off a public server that had done nothing wrong. The refusal is the
 * guard working, so it is told apart from a failure.
 */
public class OtherCoinConnectionExceptionTest {
    @Test
    public void refusalIsFoundUnderTheWrappersAHistoryLoadAddsToIt() {
        OtherCoinConnectionException refusal = new OtherCoinConnectionException("Connected to Junkcoin, not Bellscoin");
        assertTrue(OtherCoinConnectionException.isCause(refusal));
        //ElectrumServer.subscribeWalletNodes wraps it in a ServerException, and a task in an ExecutionException
        assertTrue(OtherCoinConnectionException.isCause(new ServerException(refusal)));
        assertTrue(OtherCoinConnectionException.isCause(new ExecutionException(new ServerException(new ServerException(refusal)))));
    }

    @Test
    public void otherFailuresAreNotRefusals() {
        assertFalse(OtherCoinConnectionException.isCause(null));
        assertFalse(OtherCoinConnectionException.isCause(new ServerException("Not connected to a server")));
        assertFalse(OtherCoinConnectionException.isCause(new ServerException(new IllegalStateException("Connected to Junkcoin, not Bellscoin"))));
    }

    @Test
    public void aWaitingLoadEndsWithoutAnError() {
        Wallet wallet = new Wallet("Bells");
        wallet.setCoin(Coin.BELLSCOIN);
        WalletHistoryStatusEvent event = new WalletHistoryWaitingEvent(wallet);

        //Ends the loading state as a finished load does, and is never taken for a failure
        assertInstanceOf(WalletHistoryFinishedEvent.class, event);
        assertFalse(event instanceof WalletHistoryFailedEvent);
        assertFalse(event.isLoading());
        assertNull(event.getErrorMessage());
        assertEquals("Waiting for the Bellscoin connection.", event.getStatusMessage());
    }
}
