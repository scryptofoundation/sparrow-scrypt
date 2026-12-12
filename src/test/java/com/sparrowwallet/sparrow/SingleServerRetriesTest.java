package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.event.WalletHistoryFinishedEvent;
import com.sparrowwallet.sparrow.event.WalletHistoryWaitingEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A coin with one public server (Pepecoin, Bellscoin and Luckycoin have one each) tries that server again after a wait that grows with each
 * failure in a row, and starts again from the shortest once the server has answered. The count is kept for each coin on its own.
 */
public class SingleServerRetriesTest {
    @Test
    public void eachFailedConnectionInARowWaitsLonger() {
        SingleServerRetries retries = new SingleServerRetries();

        int[] expected = {15, 30, 60, 120, 240, 240};
        for(int secs : expected) {
            assertEquals(secs, retries.connectionFailed(Coin.PEPECOIN));
        }
        assertTrue(retries.isRetrying(Coin.PEPECOIN));
    }

    @Test
    public void aServerThatConnectsAndThenRefusesTheHistoryStillWaitsLonger() {
        SingleServerRetries retries = new SingleServerRetries();

        //A server that limits requests answers the connection and refuses the history loads that follow. Connecting does not start the
        //count again, or every wallet of the coin would be read again every 15 seconds
        int[] expected = {15, 30, 60, 120, 240};
        for(int secs : expected) {
            retries.connected(Coin.PEPECOIN);
            assertEquals(secs, retries.historyFailed(Coin.PEPECOIN));
        }
    }

    @Test
    public void severalWalletsFailingOnOneConnectionCountOnce() {
        SingleServerRetries retries = new SingleServerRetries();
        retries.connected(Coin.BELLSCOIN);

        assertEquals(15, retries.historyFailed(Coin.BELLSCOIN));
        assertEquals(15, retries.historyFailed(Coin.BELLSCOIN));
        assertEquals(15, retries.historyFailed(Coin.BELLSCOIN));

        //The next connection, and its wallets fail again
        retries.connected(Coin.BELLSCOIN);
        assertEquals(30, retries.historyFailed(Coin.BELLSCOIN));
        assertEquals(30, retries.historyFailed(Coin.BELLSCOIN));
    }

    @Test
    public void aFailedConnectionAndAFailedHistoryCountTogether() {
        SingleServerRetries retries = new SingleServerRetries();

        assertEquals(15, retries.connectionFailed(Coin.LUCKYCOIN));
        retries.connected(Coin.LUCKYCOIN);
        assertEquals(30, retries.historyFailed(Coin.LUCKYCOIN));
        assertEquals(60, retries.connectionFailed(Coin.LUCKYCOIN));
    }

    @Test
    public void theWaitStartsAgainOnceTheServerHasAnswered() {
        SingleServerRetries retries = new SingleServerRetries();
        retries.connectionFailed(Coin.PEPECOIN);
        retries.connectionFailed(Coin.PEPECOIN);
        retries.connectionFailed(Coin.PEPECOIN);

        //A history loaded, or the connection lasted to its next ping
        retries.reset(Coin.PEPECOIN);
        assertFalse(retries.isRetrying(Coin.PEPECOIN));
        assertEquals(15, retries.connectionFailed(Coin.PEPECOIN));
    }

    @Test
    public void aCoinThatIsNoLongerConnectedIsForgotten() {
        SingleServerRetries retries = new SingleServerRetries();
        retries.connected(Coin.PEPECOIN);
        retries.historyFailed(Coin.PEPECOIN);
        retries.connectionFailed(Coin.PEPECOIN);

        retries.retired(Coin.PEPECOIN);
        assertFalse(retries.isRetrying(Coin.PEPECOIN));
        //Its next connection starts from the shortest wait, and its first failed history is counted
        assertEquals(15, retries.historyFailed(Coin.PEPECOIN));
    }

    @Test
    public void eachCoinIsCountedOnItsOwn() {
        SingleServerRetries retries = new SingleServerRetries();
        retries.connectionFailed(Coin.PEPECOIN);
        retries.connectionFailed(Coin.PEPECOIN);

        assertFalse(retries.isRetrying(Coin.BELLSCOIN));
        assertEquals(15, retries.connectionFailed(Coin.BELLSCOIN));
        retries.reset(Coin.BELLSCOIN);
        assertEquals(60, retries.connectionFailed(Coin.PEPECOIN));
    }

    @Test
    public void aLoadedHistoryIsAnAnswerAndAWaitingWalletIsNot() {
        Wallet wallet = new Wallet();
        wallet.setCoin(Coin.PEPECOIN);

        assertTrue(SingleServerRetries.isAnswer(new WalletHistoryFinishedEvent(wallet)));
        //Told with an event of the same kind, but no server has answered it: it waits for its coin's connection
        assertFalse(SingleServerRetries.isAnswer(new WalletHistoryWaitingEvent(wallet)));
        assertFalse(SingleServerRetries.isAnswer(new WalletHistoryFinishedEvent(null)));
    }
}
