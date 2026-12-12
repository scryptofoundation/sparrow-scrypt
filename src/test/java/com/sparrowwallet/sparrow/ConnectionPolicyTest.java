package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import javafx.concurrent.Worker;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which coins are connected, and what one coin's connection may do to the others. Each of the seven coins keeps a connection while it has an
 * open wallet, the coins on web servers as well as those on servers that push, so a change of tab restarts nothing and a failure of one
 * stays its own. With the setting off the app has one connection again, which follows the coin in front.
 * <p>
 * This replaces CoinChangeReconnectTest, which pinned that every change of the coin in front reconnects.
 */
public class ConnectionPolicyTest {
    private static final List<Coin> PUSH_COINS = List.of(Coin.LITECOIN, Coin.DOGECOIN, Coin.DINGOCOIN);
    private static final List<Coin> WEB_COINS = List.of(Coin.PEPECOIN, Coin.BELLSCOIN, Coin.LUCKYCOIN, Coin.JUNKCOIN);

    @Test
    public void everyCoinIsEitherAPushCoinOrAWebServerCoin() {
        //A coin added later has to be put on one side or the other here. Both sides keep their own connection: the side says how it is served
        Set<Coin> known = EnumSet.noneOf(Coin.class);
        known.addAll(PUSH_COINS);
        known.addAll(WEB_COINS);
        assertEquals(EnumSet.allOf(Coin.class), known);
    }

    @Test
    public void everyCoinKeepsItsOwnConnection() {
        for(Coin coin : Coin.values()) {
            assertTrue(ConnectionPolicy.keepsOwnConnection(coin, true), coin.getName());
        }
    }

    @Test
    public void theWebServerCoinsKeepTheirOwnConnectionToo() {
        //They were connected only while in front until their requests were limited and retried, and their wallets polled less often in the background
        for(Coin coin : WEB_COINS) {
            assertTrue(ConnectionPolicy.keepsOwnConnection(coin, true), coin.getName());
        }
    }

    @Test
    public void withTheSettingOffNoCoinKeepsItsOwnConnection() {
        for(Coin coin : Coin.values()) {
            assertFalse(ConnectionPolicy.keepsOwnConnection(coin, false), coin.getName());
        }
        assertFalse(ConnectionPolicy.keepsOwnConnection(null, true));
    }

    @Test
    public void eachPushCoinWithAnOpenWalletIsConnectedWhateverCoinIsInFront() {
        List<Coin> open = List.of(Coin.LITECOIN, Coin.DOGECOIN, Coin.DOGECOIN, Coin.DINGOCOIN);

        assertEquals(EnumSet.of(Coin.LITECOIN, Coin.DOGECOIN, Coin.DINGOCOIN), ConnectionPolicy.wantedCoins(open, Coin.LITECOIN, true));
        assertEquals(EnumSet.of(Coin.LITECOIN, Coin.DOGECOIN, Coin.DINGOCOIN), ConnectionPolicy.wantedCoins(open, Coin.DINGOCOIN, true));
    }

    @Test
    public void aChangeOfTheCoinInFrontLeavesThePushCoinsAsTheyAre() {
        List<Coin> open = List.of(Coin.LITECOIN, Coin.DOGECOIN, Coin.PEPECOIN, Coin.BELLSCOIN);
        Set<Coin> pushCoins = EnumSet.of(Coin.LITECOIN, Coin.DOGECOIN);

        //Whichever tab comes to the front, both push coins are still to be connected: neither is retired, so neither is restarted
        for(Coin focused : Coin.values()) {
            Set<Coin> wanted = ConnectionPolicy.wantedCoins(open, focused, true);
            assertTrue(wanted.containsAll(pushCoins), focused.getName());
        }
    }

    @Test
    public void aWebServerCoinStaysConnectedWhateverCoinIsInFront() {
        List<Coin> open = List.of(Coin.LITECOIN, Coin.PEPECOIN, Coin.BELLSCOIN);

        //Nothing is retired by a change of tab, so nothing is restarted: not for the coin that left the front nor for the one that came to it
        for(Coin focused : open) {
            assertEquals(EnumSet.of(Coin.LITECOIN, Coin.PEPECOIN, Coin.BELLSCOIN), ConnectionPolicy.wantedCoins(open, focused, true), focused.getName());
        }
    }

    @Test
    public void allSevenCoinsAreConnectedAtOnceWithAWalletOfEachOpen() {
        List<Coin> open = List.of(Coin.values());

        for(Coin focused : Coin.values()) {
            assertEquals(EnumSet.allOf(Coin.class), ConnectionPolicy.wantedCoins(open, focused, true), focused.getName());
        }
    }

    @Test
    public void theConnectionOfAWebServerCoinOpensWithItsFirstWalletAndClosesWithItsLast() {
        assertEquals(EnumSet.of(Coin.LITECOIN), ConnectionPolicy.wantedCoins(List.of(Coin.LITECOIN), Coin.LITECOIN, true));
        //A Pepecoin wallet opens behind the Litecoin tab
        assertEquals(EnumSet.of(Coin.LITECOIN, Coin.PEPECOIN), ConnectionPolicy.wantedCoins(List.of(Coin.LITECOIN, Coin.PEPECOIN), Coin.LITECOIN, true));
        assertEquals(EnumSet.of(Coin.LITECOIN, Coin.PEPECOIN), ConnectionPolicy.wantedCoins(List.of(Coin.LITECOIN, Coin.PEPECOIN, Coin.PEPECOIN), Coin.LITECOIN, true));
        //Its last wallet has closed
        assertEquals(EnumSet.of(Coin.LITECOIN), ConnectionPolicy.wantedCoins(List.of(Coin.LITECOIN), Coin.LITECOIN, true));
    }

    @Test
    public void theConnectionOfAPushCoinClosesWithItsLastWallet() {
        assertEquals(EnumSet.of(Coin.LITECOIN, Coin.DOGECOIN), ConnectionPolicy.wantedCoins(List.of(Coin.LITECOIN, Coin.DOGECOIN), Coin.LITECOIN, true));
        //The last Dogecoin wallet has closed
        assertEquals(EnumSet.of(Coin.LITECOIN), ConnectionPolicy.wantedCoins(List.of(Coin.LITECOIN), Coin.LITECOIN, true));
    }

    @Test
    public void theCoinInFrontIsConnectedWithNoWalletOpen() {
        //As before: the app connects for the coin in front at startup, before any wallet is open
        assertEquals(EnumSet.of(Coin.LITECOIN), ConnectionPolicy.wantedCoins(List.of(), Coin.LITECOIN, true));
        assertEquals(EnumSet.noneOf(Coin.class), ConnectionPolicy.wantedCoins(List.of(), null, true));
    }

    @Test
    public void withTheSettingOffOnlyTheCoinInFrontIsConnected() {
        List<Coin> open = List.of(Coin.values());

        //One connection, which follows the coin in front, for every coin: each is dropped as it leaves the front
        for(Coin focused : Coin.values()) {
            assertEquals(EnumSet.of(focused), ConnectionPolicy.wantedCoins(open, focused, false), focused.getName());
        }
    }

    @Test
    public void connectionsAreWantedWhereTheAppMeansToBeOnline() {
        //Connected, or still trying at startup, or retrying after a failure has turned the switch off
        assertTrue(ConnectionPolicy.connectionsWanted(true, Mode.ONLINE));
        assertTrue(ConnectionPolicy.connectionsWanted(false, Mode.ONLINE));
        //The switch was turned on and the mode is written a moment later
        assertTrue(ConnectionPolicy.connectionsWanted(true, Mode.OFFLINE));
        //Offline by choice stays offline: opening a wallet or changing tab connects nothing
        assertFalse(ConnectionPolicy.connectionsWanted(false, Mode.OFFLINE));
    }

    @Test
    public void theFailureOfACoinWithItsOwnConnectionLeavesTheOnlineSwitchAlone() {
        assertFalse(ConnectionPolicy.turnsOnlineOff(true, false));
        assertFalse(ConnectionPolicy.turnsOnlineOff(true, true));
    }

    @Test
    public void theFailureOfTheFollowingConnectionLeavesTheSwitchAloneWhileAnotherCoinIsConnected() {
        //Or the switch would go off with this failure and on again with the next answer from the other coin's server
        assertFalse(ConnectionPolicy.turnsOnlineOff(false, true));
    }

    @Test
    public void theFailureOfTheOnlyConnectionTurnsTheSwitchOffAsBefore() {
        //Every coin with the setting off, where the app has one connection
        assertTrue(ConnectionPolicy.turnsOnlineOff(false, false));
    }

    @Test
    public void withAConnectionPerCoinNoCoinsFailureTurnsTheSwitchOff() {
        //One rule for all seven: the failure is the coin's own, whether or not another coin is connected, and the switch stays the user's
        for(Coin coin : Coin.values()) {
            for(boolean anotherCoinConnected : new boolean[] {false, true}) {
                assertFalse(ConnectionPolicy.turnsOnlineOff(ConnectionPolicy.keepsOwnConnection(coin, true), anotherCoinConnected), coin.getName());
            }
            //With the setting off the failure of the one connection turns it off, as before
            assertTrue(ConnectionPolicy.turnsOnlineOff(ConnectionPolicy.keepsOwnConnection(coin, false), false), coin.getName());
        }
    }

    @Test
    public void aSinglePublicServerIsRetriedAfterAWaitThatDoublesUpToFourMinutes() {
        int[] expected = {15, 30, 60, 120, 240, 240, 240};
        for(int failures = 1; failures <= expected.length; failures++) {
            assertEquals(expected[failures - 1], ConnectionPolicy.singleServerRetrySecs(failures), failures + " failures");
        }
        assertEquals(240, ConnectionPolicy.singleServerRetrySecs(1000));
        assertEquals(15, ConnectionPolicy.singleServerRetrySecs(0));
    }

    @Test
    public void aRunningOrWaitingServiceIsNotStartedAgainByAChangeOfTabOrWallets() {
        for(boolean retryFailed : new boolean[] {false, true}) {
            assertFalse(ConnectionPolicy.startsOnSync(Worker.State.RUNNING, retryFailed));
            //Connected and waiting for its next ping, or waiting to retry after a failure
            assertFalse(ConnectionPolicy.startsOnSync(Worker.State.SCHEDULED, retryFailed));
            assertFalse(ConnectionPolicy.startsOnSync(Worker.State.SUCCEEDED, retryFailed));
        }
    }

    @Test
    public void aNewOrCancelledServiceIsStarted() {
        for(boolean retryFailed : new boolean[] {false, true}) {
            assertTrue(ConnectionPolicy.startsOnSync(Worker.State.READY, retryFailed));
            //Cancelled by going offline, and the app is online again
            assertTrue(ConnectionPolicy.startsOnSync(Worker.State.CANCELLED, retryFailed));
        }
    }

    @Test
    public void aServiceThatStoppedAfterAFailureIsStartedOnlyWhereThatIsAskedFor() {
        //Not by another coin's wallet opening or another tab coming to the front: the certificate question would be asked again each time
        assertFalse(ConnectionPolicy.startsOnSync(Worker.State.FAILED, false));
        //On going online, and for the coin that has just come to the front
        assertTrue(ConnectionPolicy.startsOnSync(Worker.State.FAILED, true));
    }

    @Test
    public void torIsNeededByACoinWithAnOnionServerAndNoProxy() {
        assertTrue(ConnectionPolicy.needsInternalTor(false, true, false));
        //A clearnet server never needs it, whatever else is set
        assertFalse(ConnectionPolicy.needsInternalTor(false, false, false));
        assertFalse(ConnectionPolicy.needsInternalTor(true, false, true));
        //The user's proxy reaches the onion server
        assertFalse(ConnectionPolicy.needsInternalTor(true, true, false));
        //Until it failed for this coin, which then leaves it for the app's own Tor
        assertTrue(ConnectionPolicy.needsInternalTor(true, true, true));
    }

    @Test
    public void mwebStartsAndStopsOnLitecoinsConnectionOnly() {
        assertTrue(ConnectionPolicy.isMwebConnection(Coin.LITECOIN, Coin.DOGECOIN));
        assertTrue(ConnectionPolicy.isMwebConnection(Coin.LITECOIN, Coin.LITECOIN));

        //Another coin connecting or disconnecting, with Litecoin in front or not, says nothing about Litecoin's connection
        for(Coin coin : Coin.values()) {
            if(coin != Coin.LITECOIN) {
                assertFalse(ConnectionPolicy.isMwebConnection(coin, Coin.LITECOIN), coin.getName());
                assertFalse(ConnectionPolicy.isMwebConnection(coin, coin), coin.getName());
            }
        }
    }

    @Test
    public void anEventThatNamesNoCoinIsTakenForTheCoinInFront() {
        assertTrue(ConnectionPolicy.isMwebConnection(null, Coin.LITECOIN));
        assertFalse(ConnectionPolicy.isMwebConnection(null, Coin.DOGECOIN));
        assertFalse(ConnectionPolicy.isMwebConnection(null, null));
    }
}
