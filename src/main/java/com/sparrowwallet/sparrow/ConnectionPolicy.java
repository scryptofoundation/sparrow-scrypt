package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import javafx.concurrent.Worker;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;

/**
 * Which coins have a server connection, and what one coin's connection may do to the rest of the app. The decisions are kept here, apart from
 * the services that act on them, so that each can be read and tested on its own.
 * <p>
 * Every coin keeps a connection of its own for as long as it has an open wallet, whatever kind of server it has. A coin whose server is a
 * web (Esplora) server has to be polled, one request per address, and the public ones limit requests: its requests are held to a limit for
 * each host and retried after a growing delay (net/esplora/HostRequestLimiter, EsploraRetry), and its wallets poll less often while it is not
 * the coin in front (wallet/WebPollSchedule). With the setting off the app has one connection, which follows the coin in front.
 */
public final class ConnectionPolicy {
    //The wait before a coin's one public server is tried again: doubled with each failure in a row, up to four minutes
    static final int SINGLE_SERVER_RETRY_SECS = 15;
    static final int SINGLE_SERVER_RETRY_MAX_SECS = 240;

    private ConnectionPolicy() {
    }

    /**
     * Whether the coin keeps a connection of its own while it has an open wallet, whatever coin is in front. This is the one place that says
     * so: a coin for which it is false is connected only while it is in front. It is every coin, on a server that pushes or on a web server
     * alike, where the setting is on.
     *
     * @param connectionPerCoin the setting. Off, no coin keeps its own connection and the app has one, which follows the coin in front
     */
    public static boolean keepsOwnConnection(Coin coin, boolean connectionPerCoin) {
        return connectionPerCoin && coin != null;
    }

    /**
     * The coins that are to be connected while the app is online: every coin that keeps its own connection and has an open wallet, and the
     * coin in front. The coin in front is connected with or without a wallet, as it always was, which with the setting off is the only
     * coin that is.
     */
    public static Set<Coin> wantedCoins(Collection<Coin> openWalletCoins, Coin focusedCoin, boolean connectionPerCoin) {
        Set<Coin> wanted = EnumSet.noneOf(Coin.class);
        for(Coin coin : openWalletCoins) {
            if(keepsOwnConnection(coin, connectionPerCoin)) {
                wanted.add(coin);
            }
        }

        if(focusedCoin != null) {
            wanted.add(focusedCoin);
        }

        return wanted;
    }

    /**
     * Whether the app means to be connected. The online property is only set once a connection has succeeded, so the mode the user chose is
     * asked as well: a coin whose server is down at startup must not keep the others from connecting. Only offline by choice stays so.
     */
    public static boolean connectionsWanted(boolean online, Mode mode) {
        return online || mode == Mode.ONLINE;
    }

    /**
     * Whether a failed connection turns the online switch off, as a failure did while the app had one connection. Not for a coin that keeps
     * its own connection: its failure is its own and it goes on retrying. Not while another coin is connected either, or the switch would
     * be turned off by this failure and on again by the next answer of the other coin's server.
     * <p>
     * So with a connection per coin the switch is the user's alone: no failure of any coin, on a server that pushes or on a web server,
     * turns it off, and the coin that failed shows as failed while the others stay connected. With the setting off the one connection's
     * failure turns it off, as it always did.
     */
    public static boolean turnsOnlineOff(boolean keepsOwnConnection, boolean anotherCoinConnected) {
        return !keepsOwnConnection && !anotherCoinConnected;
    }

    /**
     * The seconds to wait before trying again the one public server of a coin, after the given number of failures in a row: 15, 30, 60, 120
     * and then 240 each time. A coin with several public servers changes to another and tries that at once. One with a single server has
     * nowhere else to go, and asking a server that is down or limiting requests every few seconds only adds to what it is refusing. The
     * count starts again once the server has answered: see SingleServerRetries.
     */
    public static int singleServerRetrySecs(int failures) {
        int doublings = Math.min(Math.max(failures, 1) - 1, 16);
        return (int)Math.min((long)SINGLE_SERVER_RETRY_SECS << doublings, SINGLE_SERVER_RETRY_MAX_SECS);
    }

    /**
     * Whether a coin's connection service is started when the connections are matched to the open wallets and the coin in front. One that
     * is running, or waiting to retry, is left alone, which is what keeps a change of tab from restarting anything. One that has stopped
     * after a failure it does not retry (a certificate the user declined, a server that is not configured) is started again only where that is
     * asked for: on going online, and for the coin that has just come to the front.
     */
    public static boolean startsOnSync(Worker.State state, boolean retryFailed) {
        return switch(state) {
            case READY, CANCELLED -> true;
            case FAILED -> retryFailed;
            //A run that has just succeeded schedules its next one itself
            case SCHEDULED, RUNNING, SUCCEEDED -> false;
        };
    }

    /**
     * Whether a coin's connection is made over the app's own Tor, which then has to be running before the connection is started: where its
     * server is an onion address and no proxy is in use, or the proxy failed for this coin and it has left it for Tor. Asked coin by coin, so
     * that Tor is started when any coin to be connected needs it and the coins that do not need it are not kept waiting.
     */
    public static boolean needsInternalTor(boolean useProxy, boolean onionServer, boolean fallenBackToTor) {
        return onionServer && (!useProxy || fallenBackToTor);
    }

    /**
     * Whether a connection event is one the MWEB client starts or stops on. MWEB is Litecoin's, so only the connection of a coin that has it
     * counts: the connection of another coin coming or going says nothing about Litecoin's. An event that names no coin is taken for the coin
     * in front, as every event was before they named one.
     */
    public static boolean isMwebConnection(Coin eventCoin, Coin focusedCoin) {
        Coin coin = eventCoin == null ? focusedCoin : eventCoin;
        return coin != null && coin.isMwebSupported();
    }
}
