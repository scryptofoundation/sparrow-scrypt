package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Whether the app is online is one switch. What a connection is doing is said per coin, from the events of that coin's connection: one coin
 * being connected says nothing about another.
 */
public class CoinConnectionStatesTest {
    @Test
    public void aCoinNoEventHasNamedIsNotConnected() {
        CoinConnectionStates states = new CoinConnectionStates();
        for(Coin coin : Coin.values()) {
            assertEquals(CoinConnectionState.NOT_CONNECTED, states.get(coin));
            assertFalse(states.isConnected(coin));
        }
        assertEquals(CoinConnectionState.NOT_CONNECTED, states.get(null));
        assertFalse(states.isConnected(null));
    }

    @Test
    public void aConnectionIsItsOwnCoinsAlone() {
        CoinConnectionStates states = new CoinConnectionStates();
        states.connecting(Coin.DOGECOIN);
        assertEquals(CoinConnectionState.CONNECTING, states.get(Coin.DOGECOIN));
        assertFalse(states.isConnected(Coin.DOGECOIN));

        states.connected(Coin.DOGECOIN);
        assertTrue(states.isConnected(Coin.DOGECOIN));

        //Dingocoin shares Dogecoin's genesis block, and Litecoin is the coin the app starts on: neither is connected by Dogecoin's connection
        assertEquals(CoinConnectionState.NOT_CONNECTED, states.get(Coin.DINGOCOIN));
        assertEquals(CoinConnectionState.NOT_CONNECTED, states.get(Coin.LITECOIN));

        states.disconnected(Coin.DOGECOIN);
        assertEquals(CoinConnectionState.NOT_CONNECTED, states.get(Coin.DOGECOIN));
    }

    /**
     * A failing connection is closed before its failure is reported, and the event of that closing arrives after the event of the failure.
     * The coin is still failed after both, until the next attempt starts.
     */
    @Test
    public void aFailureOutlastsTheClosingOfTheFailedConnection() {
        CoinConnectionStates states = new CoinConnectionStates();
        states.connecting(Coin.PEPECOIN);
        states.failed(Coin.PEPECOIN);
        states.disconnected(Coin.PEPECOIN);
        assertEquals(CoinConnectionState.FAILED, states.get(Coin.PEPECOIN));

        states.connecting(Coin.PEPECOIN);
        assertEquals(CoinConnectionState.CONNECTING, states.get(Coin.PEPECOIN));
    }

    @Test
    public void aCoinTheConnectionHasLeftIsNotConnectedWhateverItWas() {
        CoinConnectionStates states = new CoinConnectionStates();
        states.failed(Coin.PEPECOIN);
        states.connected(Coin.LITECOIN);
        states.abandoned(Coin.PEPECOIN);

        assertEquals(CoinConnectionState.NOT_CONNECTED, states.get(Coin.PEPECOIN));
        assertTrue(states.isConnected(Coin.LITECOIN));
    }

    /**
     * Several coins are connected at once, each by its own connection. What happens to the connection of one, its failing, its closing or
     * its being given up, leaves the state of the others as it was.
     */
    @Test
    public void theFailureOrClosingOfOneCoinsConnectionLeavesTheOthersConnected() {
        CoinConnectionStates states = new CoinConnectionStates();
        states.connected(Coin.LITECOIN);
        states.connected(Coin.DOGECOIN);
        states.connected(Coin.DINGOCOIN);

        states.failed(Coin.DOGECOIN);
        states.disconnected(Coin.DOGECOIN);
        assertEquals(CoinConnectionState.FAILED, states.get(Coin.DOGECOIN));
        assertTrue(states.isConnected(Coin.LITECOIN));
        //Dingocoin shares Dogecoin's genesis block, and is not failed with it
        assertTrue(states.isConnected(Coin.DINGOCOIN));

        //Dogecoin retries on its own and connects again, while Dingocoin's last wallet closes
        states.connecting(Coin.DOGECOIN);
        states.connected(Coin.DOGECOIN);
        states.abandoned(Coin.DINGOCOIN);
        states.disconnected(Coin.DINGOCOIN);
        assertTrue(states.isConnected(Coin.DOGECOIN));
        assertTrue(states.isConnected(Coin.LITECOIN));
        assertEquals(CoinConnectionState.NOT_CONNECTED, states.get(Coin.DINGOCOIN));
    }

    @Test
    public void goingOfflineLeavesNoCoinConnectedOrFailed() {
        CoinConnectionStates states = new CoinConnectionStates();
        states.connected(Coin.LITECOIN);
        states.failed(Coin.PEPECOIN);
        states.connecting(Coin.DOGECOIN);
        states.offline();

        for(Coin coin : Coin.values()) {
            assertEquals(CoinConnectionState.NOT_CONNECTED, states.get(coin));
        }
    }

    @Test
    public void anEventThatNamesNoCoinChangesNothing() {
        CoinConnectionStates states = new CoinConnectionStates();
        states.connected(Coin.LITECOIN);
        states.connecting(null);
        states.connected(null);
        states.failed(null);
        states.disconnected(null);
        states.abandoned(null);

        assertTrue(states.isConnected(Coin.LITECOIN));
        assertEquals(CoinConnectionState.NOT_CONNECTED, states.get(null));
    }
}
