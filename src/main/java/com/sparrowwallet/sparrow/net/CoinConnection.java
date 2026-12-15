package com.sparrowwallet.sparrow.net;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.protocol.BlockHeader;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.wallet.BlockTransaction;
import com.sparrowwallet.sparrow.io.Server;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Everything the app knows about the server connection of one coin: the transport and the RPC client that talks over it, what the server is
 * capable of, and what has been learned from it (script hash statuses, transactions, headers, proofs, tip health, recent mempool activity).
 * <p>
 * This was static state of ElectrumServer while the app had one connection for all coins. It is held per coin so that nothing one chain's
 * server said can be read by a wallet of another chain: script hashes are identical across these chains, and so are heights.
 * <p>
 * An instance outlives its transport. Closing the connection resets only what belongs to the socket, so a reconnection to the same coin's
 * server does not fetch every history again. The registry (CoinConnections) decides how long the instance itself is kept.
 */
public class CoinConnection {
    private final Coin coin;

    CloseableTransport transport;

    final Map<String, String> subscribedScriptHashes = Collections.synchronizedMap(new HashMap<>());

    Server previousServer;

    final Map<String, String> retrievedScriptHashes = Collections.synchronizedMap(new HashMap<>());

    final Map<Sha256Hash, BlockTransaction> retrievedTransactions = new ConcurrentHashMap<>();

    final Map<Integer, BlockHeader> retrievedBlockHeaders = new ConcurrentHashMap<>();

    final Map<Sha256Hash, BlockTransaction> broadcastedTransactions = new ConcurrentHashMap<>();

    final Set<String> sameHeightTxioScriptHashes = ConcurrentHashMap.newKeySet();

    final Set<String> reorgInvalidatedScriptHashes = ConcurrentHashMap.newKeySet();

    volatile HeaderStore headerStore;

    //Not the ElectrumServer class monitor that getTransport() uses: a store load or re-walk would then block every transport acquisition for its duration
    final Object headerStoreLock = new Object();

    //Serialises fetch and append across the header sync service and the wallet history threads, which sync concurrently by design
    final Object headerSyncLock = new Object();

    //Session cache of headers below the last pin, verified by hash linkage to it and deliberately never persisted
    final Map<Integer, BlockHeader> verifiedHistoricalHeaders = new ConcurrentHashMap<>();

    //Session cache of the transactions proven at a height, keyed by the pair proven. Kept across servers, since a proof reconstructs a header the
    //compiled in checkpoints anchor rather than anything the server that supplied it vouches for, and dropped only where a reorg replaces the block
    final Map<String, BlockHeader> provenTransactionHeaders = new ConcurrentHashMap<>();

    //Counts the rewinds of the header store, so that a proof can tell whether one happened while it was being obtained. Written under headerSyncLock
    volatile int reorgCount;

    //Counts each time what the server said of every address is forgotten: where the connection is made again, and where it changes to another
    //server. A read of a wallet's history that one of these falls inside compares what the wallet holds against nothing
    final java.util.concurrent.atomic.AtomicInteger forgottenCount = new java.util.concurrent.atomic.AtomicInteger();

    //The deepest fork point the store has been rewound to this session, or that a wallet loaded in it was found to hold a proof from above, at or above
    //which a stored height may have been proven against an orphaned header. Written only under headerSyncLock, which is what makes the min atomic;
    //volatile is for the readers that do not take it
    volatile int lastReorgForkHeight = Integer.MAX_VALUE;

    final Map<Integer, WalletSyncLock> walletSyncLocks = Collections.synchronizedMap(new HashMap<>());

    final Map<String, SilentPaymentsScanCache> spScanCaches = new ConcurrentHashMap<>();

    volatile long lastTipReceivedAt;

    volatile Sha256Hash lastTipHash;

    volatile boolean staleTipWarned;

    volatile boolean invalidTipWarned;

    //Whether the connected server has announced a tip at or above the last pinned header, which the chain cannot then rewind below
    volatile boolean tipReachedCheckpoints;

    volatile long lastTipWarningLoggedAt;

    //Filters the dialogs rather than the verification, so the passes that re-attempt a refused transaction do not raise it again
    final Set<String> proofWarnedPairs = ConcurrentHashMap.newKeySet();

    //Tracked apart, since being proven wrong must still be raised where the pair was only refused on an earlier pass, while the reverse adds nothing
    final Set<String> proofsShownFalseWarnedPairs = ConcurrentHashMap.newKeySet();

    final Map<String, Integer> subscribedRecent = new ConcurrentHashMap<>();

    final Map<String, String> broadcastRecent = new ConcurrentHashMap<>();

    final Map<String, BlockTransaction> confirmingRecent = new ConcurrentHashMap<>();

    //Fetched over this connection, so it is only ever rebroadcast on it
    volatile ElectrumServer.RecentTransactions latestRecent;

    ElectrumServerRpc electrumServerRpc = new SimpleElectrumServerRpc();

    ServerCapability serverCapability;

    //The coin whose configured server the current transport is connected to, set once the server has answered the version handshake and
    //cleared when the connection closes. Null between the two, which is why it is kept apart from the coin this state is registered under.
    //Wallet services compare against this so a wallet never syncs against another chain's server - P2PKH scriptPubKeys are byte-identical
    //across the Scrypto chains, so without this a reused key could silently ingest wrong-chain history.
    volatile Coin connectedCoin;

    //Esplora is stateless HTTP with no persistent transport, so isConnected() cannot derive its answer
    //from the transport - this tracks whether the Esplora backend answered its last connect/ping.
    volatile boolean esploraConnected;

    //Esplora's own proxied HTTP client, its proxy fixed at creation. Deliberately not the shared AppServices client,
    //whose proxy other code can change or clear while Esplora is using it. Null when connecting directly.
    HttpClientService esploraHttpClient;

    final Set<Sha256Hash> unsignedWarnedTxids = ConcurrentHashMap.newKeySet();

    final Set<Sha256Hash> uncheckedWarnedTxids = ConcurrentHashMap.newKeySet();

    CoinConnection(Coin coin) {
        this.coin = coin;
    }

    /** The coin this state belongs to: the key it is registered under, whether or not a connection is open */
    public Coin getCoin() {
        return coin;
    }

    static class WalletSyncLock {
        public boolean scriptHashesInitialized;
        public boolean storedProofsChecked;
        public Integer storedProofsFromHeight;
    }
}
