package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Coin;
import javafx.application.Platform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The registry of connection state by coin. Code finds its connection from the coin its thread is scoped to (Coin.beginScope), which is how the
 * app already keeps the derivation of one chain apart from another.
 * <p>
 * It holds an entry for every coin that has a connection, several at once: opening the connection of one coin leaves the entries of the
 * others alone. An entry is kept across reconnections to its own coin's server, and removed when its coin is no longer to be connected.
 * <p>
 * The key is the coin and nothing else. Dogecoin and Dingocoin share a genesis block, and a Legacy script hash is the same on every one of
 * these chains, so neither could tell two connections apart.
 */
public final class CoinConnections {
    private static final Logger log = LoggerFactory.getLogger(CoinConnections.class);

    private static final Map<Coin, CoinConnection> connections = new EnumMap<>(Coin.class);

    //The proxy each coin's connection has given up for the app's own Tor, by the address of that proxy. Kept apart from the connection states
    //above, which are removed when their coin is no longer connected, and for the session only: the proxy setting itself is the user's
    private static final Map<Coin, String> torFallbacks = new EnumMap<>(Coin.class);

    //Private helpers that resolve the coin for the method that called them, which is the one worth naming
    private static final Set<String> PASS_THROUGH_METHODS = Set.of("ElectrumServer.conn", "AppServices.currentCoin");

    private CoinConnections() {
    }

    /** The connection state registered for the given coin, or null where that coin has no connection */
    public static synchronized CoinConnection get(Coin coin) {
        return coin == null ? null : connections.get(coin);
    }

    /** The connection state of the given coin, registered where it was not. The entries of other coins are left as they are */
    static synchronized CoinConnection open(Coin coin) {
        if(coin == null) {
            throw new IllegalArgumentException("A connection is opened for a coin");
        }

        return connections.computeIfAbsent(coin, CoinConnection::new);
    }

    /**
     * Forgets the connection state of the given coin without closing anything, and returns it, or null where there was none. The states of
     * the other coins are left as they are.
     */
    static synchronized CoinConnection remove(Coin coin) {
        return coin == null ? null : connections.remove(coin);
    }

    /** Forgets the connection state of every coin but the given one without closing anything, for tests that put one fake server behind it */
    static synchronized void retainOnly(Coin coin) {
        connections.keySet().removeIf(other -> other != coin);
    }

    /** Every registered connection state */
    static synchronized List<CoinConnection> all() {
        return new ArrayList<>(connections.values());
    }

    /**
     * The connection state of the given coin for a caller that only reads it or goes on to ask for its transport: the registered entry, and where
     * there is none an empty one that is not registered. Nothing has been learned from a server this coin is not connected to, and asking the empty
     * one for a transport fails as not connected. What is written to it is lost, so a connection is opened before anything is recorded on it.
     */
    static CoinConnection of(Coin coin) {
        CoinConnection connection = get(coin);
        return connection != null ? connection : new CoinConnection(coin);
    }

    /** The connection state of the coin the calling thread acts for. See currentCoin() for which coin that is, and where there is none */
    static CoinConnection current() {
        return of(currentCoin());
    }

    /**
     * The coin the calling thread acts for: the coin it is scoped to (Coin.beginScope), and outside a scope the focused coin on the JavaFX
     * application thread only, where that is the coin of the tab in front. On any other thread without a scope this fails with an error that
     * names the caller. It never falls back to the focused coin there: that coin may be of another chain than the one the work is for, and
     * between these chains a height or a script hash of the wrong one is indistinguishable from a right one.
     */
    public static Coin currentCoin() {
        Coin scoped = Coin.getScoped();
        if(scoped != null) {
            return scoped;
        }

        return resolve(null, Platform.isFxApplicationThread(), Coin.getGlobal(), CoinConnections::describeCaller);
    }

    //The rule itself, apart from where its inputs come from so that it can be tested without the JavaFX toolkit
    static Coin resolve(Coin scoped, boolean applicationThread, Coin focused, Supplier<String> caller) {
        if(scoped != null) {
            return scoped;
        }

        if(applicationThread) {
            return focused;
        }

        IllegalStateException e = new IllegalStateException("No coin scope on thread \"" + Thread.currentThread().getName() + "\" for " + caller.get()
                + ". Work off the application thread must run inside Coin.beginScope(coin) and Coin.endScope(previous) for the coin of the"
                + " connection or wallet it serves, or name that coin. The focused coin is not used here: it may be another chain's.");
        //Background task failures are often consumed by the task's failed state, so log loudly here too
        log.error(e.getMessage(), e);
        throw e;
    }

    //The entry point that asked for the coin and what called it, skipping the frames that only pass the question on
    private static String describeCaller() {
        List<StackWalker.StackFrame> frames = StackWalker.getInstance().walk(stream -> stream
                .filter(frame -> !isOwnFrame(frame.getClassName()))
                .filter(frame -> !PASS_THROUGH_METHODS.contains(simpleName(frame) + "." + frame.getMethodName()))
                .limit(2).toList());
        if(frames.isEmpty()) {
            return "an unknown caller";
        }

        String description = describe(frames.getFirst());
        return frames.size() > 1 ? description + ", called from " + describe(frames.get(1)) : description;
    }

    //This class and what the compiler makes for it, but not a class that merely starts with its name
    private static boolean isOwnFrame(String className) {
        String own = CoinConnections.class.getName();
        return className.equals(own) || className.startsWith(own + "$");
    }

    private static String describe(StackWalker.StackFrame frame) {
        return simpleName(frame) + "." + frame.getMethodName() + "(" + frame.getFileName() + ":" + frame.getLineNumber() + ")";
    }

    private static String simpleName(StackWalker.StackFrame frame) {
        String className = frame.getClassName();
        return className.substring(className.lastIndexOf('.') + 1);
    }

    /**
     * The one coin that is connected, or null where none is or several are. With several connected there is no one coin to give, and picking
     * one of them would be a guess: a caller that has a coin asks whether that coin is connected instead.
     */
    public static synchronized Coin getConnectedCoin() {
        Coin only = null;
        for(CoinConnection connection : connections.values()) {
            Coin connectedCoin = connection.connectedCoin;
            if(connectedCoin != null) {
                if(only != null && only != connectedCoin) {
                    return null;
                }
                only = connectedCoin;
            }
        }

        return only;
    }

    /** The coins that are connected: those whose server has answered and whose connection has not been closed since */
    public static synchronized Set<Coin> getConnectedCoins() {
        Set<Coin> connected = EnumSet.noneOf(Coin.class);
        for(CoinConnection connection : connections.values()) {
            Coin connectedCoin = connection.connectedCoin;
            if(connectedCoin != null) {
                connected.add(connectedCoin);
            }
        }

        return connected;
    }

    /**
     * Records that the given coin's connection is made over the app's own Tor from now on, the given proxy having failed for it. The other
     * coins go on using the proxy: one coin's failure does not change the setting they all share.
     */
    public static synchronized void fallBackToTor(Coin coin, String proxyServer) {
        if(coin != null && proxyServer != null) {
            torFallbacks.put(coin, proxyServer);
        }
    }

    /**
     * Whether the given coin's connection is made over the app's own Tor in place of the given proxy. Not where the proxy has been changed
     * since it failed: another proxy is tried.
     */
    public static synchronized boolean isFallenBackToTor(Coin coin, String proxyServer) {
        return coin != null && proxyServer != null && proxyServer.equals(torFallbacks.get(coin));
    }

    /** Forgets every connection state without closing anything, for tests */
    static synchronized void clear() {
        connections.clear();
        torFallbacks.clear();
    }
}
