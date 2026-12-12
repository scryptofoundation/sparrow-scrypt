package com.sparrowwallet.sparrow.net.esplora;

import com.github.arteam.simplejsonrpc.client.Transport;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.protocol.Transaction;
import com.sparrowwallet.drongo.wallet.BlockTransactionHash;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.drongo.wallet.WalletNode;
import com.sparrowwallet.sparrow.net.BlockHeaderTip;
import com.sparrowwallet.sparrow.net.BlockHeaders;
import com.sparrowwallet.sparrow.net.BlockStats;
import com.sparrowwallet.sparrow.net.ElectrumServerRpc;
import com.sparrowwallet.sparrow.net.ElectrumServerRpcException;
import com.sparrowwallet.sparrow.net.ScriptHashTx;
import com.sparrowwallet.sparrow.net.ServerFeatures;
import com.sparrowwallet.sparrow.net.SilentPaymentsSubscription;
import com.sparrowwallet.sparrow.net.TransactionMerkleProof;
import com.sparrowwallet.sparrow.net.UnsupportedMethodException;
import com.sparrowwallet.sparrow.net.VerboseTransaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * An {@link ElectrumServerRpc} backed by an Esplora REST API rather than the Electrum JSON-RPC protocol.
 *
 * The Nintondo-family chains (Pepecoin, Luckycoin, Bellscoin, Dingocoin) have no public Electrum servers,
 * only Esplora, so a Sparrow build for them talks to those existing public instances via {@link
 * EsploraClient}. The {@link Transport} passed to each method is unused; requests go over HTTP.
 *
 * Esplora indexes by address, not scripthash, and Sparrow's history/subscription requests are keyed by
 * derivation path, so each path is resolved to its wallet address before querying. Esplora also has no
 * push subscriptions - {@link #subscribeScriptHashes} returns the current status computed from history,
 * and change detection is driven by polling in the connecting layer rather than server notifications.
 */
public class EsploraServerRpc implements ElectrumServerRpc {
    private static final Logger log = LoggerFactory.getLogger(EsploraServerRpc.class);

    private final EsploraClient client;
    //The coin this connection was opened for. Captured here rather than read per call: the fee refresh runs
    //later on the polling thread, and a coin change tears this connection down and builds a new adapter.
    private final com.sparrowwallet.drongo.Coin coin;

    public EsploraServerRpc(String baseUrl) {
        this(baseUrl, null);
    }

    public boolean isProxied() {
        return client.isProxied();
    }

    /** Whether this server has said, at any time since the app started, that it limits requests. A wallet then polls it of fewer addresses. */
    public boolean isLimited() {
        return client.isLimited();
    }

    /** @param proxiedClient the app's HTTP client carrying Tor or the user's proxy, or null to connect directly */
    public EsploraServerRpc(String baseUrl, com.sparrowwallet.sparrow.net.HttpClientService proxiedClient) {
        this.client = new EsploraClient(baseUrl, proxiedClient);
        this.coin = com.sparrowwallet.drongo.Coin.get();
    }

    /** sat/vB as the chain measures it, converted to the BTC/kB the Electrum protocol reports. */
    private static double toBtcPerKb(double satPerVb) {
        return satPerVb * 1000.0 / Transaction.SATOSHIS_PER_BITCOIN;
    }

    @Override
    public void ping(Transport transport) {
        try {
            client.getTipHeight();
        } catch(EsploraException e) {
            throw new ElectrumServerRpcException("Esplora server unreachable", e);
        }
    }

    @Override
    public List<String> getServerVersion(Transport transport, String clientName, String[] supportedVersions) {
        //Not an Electrum server; report a synthetic identity so capability detection uses defaults.
        return List.of("Esplora", "1.4");
    }

    @Override
    public String getServerBanner(Transport transport) {
        return "Esplora";
    }

    @Override
    public BlockHeaderTip subscribeBlockHeaders(Transport transport) {
        try {
            BlockHeaderTip tip = new BlockHeaderTip();
            tip.height = client.getTipHeight();
            //Header hex is left null: it is not available uniformly across dialects, and the tip is used
            //for its height. BlockHeaderTip.getBlockHeader() tolerates a null hex.
            return tip;
        } catch(EsploraException e) {
            throw new ElectrumServerRpcException("Could not retrieve chain tip", e);
        }
    }

    @Override
    public Map<String, ScriptHashTx[]> getScriptHashHistory(Transport transport, Wallet wallet, Map<String, String> pathScriptHashes, boolean failOnError) {
        return getHistory(wallet, pathScriptHashes, failOnError, false);
    }

    @Override
    public Map<String, ScriptHashTx[]> getScriptHashMempool(Transport transport, Wallet wallet, Map<String, String> pathScriptHashes, boolean failOnError) {
        return getHistory(wallet, pathScriptHashes, failOnError, true);
    }

    private Map<String, ScriptHashTx[]> getHistory(Wallet wallet, Map<String, String> pathScriptHashes, boolean failOnError, boolean mempoolOnly) {
        Map<String, String> pathAddresses = getPathAddresses(wallet);
        Map<String, ScriptHashTx[]> result = new LinkedHashMap<>();

        for(String path : pathScriptHashes.keySet()) {
            String address = pathAddresses.get(path);
            if(address == null) {
                //Without the wallet we cannot map a scripthash back to an address. This happens on the
                //subscription-driven refetch path, which the Esplora connection layer handles by polling.
                if(failOnError) {
                    throw new ElectrumServerRpcException("Cannot resolve address for path " + path + " without a wallet");
                }
                result.put(path, new ScriptHashTx[] {ScriptHashTx.ERROR_TX});
                continue;
            }

            try {
                List<EsploraClient.EsploraTransaction> txs = client.getAddressTransactions(address, pathScriptHashes.get(path));
                List<ScriptHashTx> scriptHashTxes = new ArrayList<>();
                for(EsploraClient.EsploraTransaction tx : txs) {
                    if(mempoolOnly && tx.isConfirmed()) {
                        continue;
                    }
                    scriptHashTxes.add(new ScriptHashTx(tx.getHeight(), tx.txid(), tx.getFee()));
                }
                result.put(path, scriptHashTxes.toArray(new ScriptHashTx[0]));
            } catch(EsploraException e) {
                if(failOnError) {
                    throw new ElectrumServerRpcException("Failed to retrieve history for " + address, e);
                }
                log.warn("Failed to retrieve history for " + address + " (" + e.getMessage() + ")");
                result.put(path, new ScriptHashTx[] {ScriptHashTx.ERROR_TX});
            }
        }

        return result;
    }

    @Override
    public Map<String, String> subscribeScriptHashes(Transport transport, Wallet wallet, Map<String, String> pathScriptHashes) {
        Map<String, String> pathAddresses = getPathAddresses(wallet);
        Map<String, String> statuses = new LinkedHashMap<>();

        for(String path : pathScriptHashes.keySet()) {
            String address = pathAddresses.get(path);
            if(address == null) {
                statuses.put(path, null);
                continue;
            }

            try {
                List<EsploraClient.EsploraTransaction> txs = client.getAddressTransactions(address, pathScriptHashes.get(path));
                statuses.put(path, computeStatus(txs));
            } catch(EsploraException e) {
                if(isNoAnswer(e)) {
                    //A null status says the address has no history. A server that refused the request or failed has said nothing of the kind,
                    //and taking it so leaves the address out of the wallet and never asked of again: the load fails instead, and is made again
                    throw new ElectrumServerRpcException("The server did not answer for address " + address + " (" + e.getMessage() + ")", e);
                }
                log.warn("Failed to compute status for " + address + " (" + e.getMessage() + ")");
                statuses.put(path, null);
            }
        }

        return statuses;
    }

    /**
     * Whether a failed request says nothing about what was asked: the server refused it as one too many (HTTP 429), failed (5xx), or gave no
     * answer that could be read. Any other answer is the server's own about what was asked, and is taken as it was before.
     */
    static boolean isNoAnswer(EsploraException e) {
        int status = e.getStatus();
        return status < 0 || status == 429 || (status >= 500 && status <= 599);
    }

    /**
     * The Electrum scripthash status: the SHA256 of the concatenated "tx_hash:height:" of the address
     * history, ordered confirmed-ascending then unconfirmed. Matches ElectrumServer's local computation,
     * so change detection behaves as with an Electrum server.
     */
    private String computeStatus(List<EsploraClient.EsploraTransaction> txs) {
        if(txs.isEmpty()) {
            return null;
        }

        List<EsploraClient.EsploraTransaction> ordered = new ArrayList<>(txs);
        ordered.sort(Comparator.comparingInt(tx -> tx.getHeight() <= 0 ? Integer.MAX_VALUE : tx.getHeight()));

        StringBuilder status = new StringBuilder();
        for(EsploraClient.EsploraTransaction tx : ordered) {
            status.append(tx.txid()).append(":").append(tx.getHeight()).append(":");
        }

        return Utils.bytesToHex(Sha256Hash.hash(status.toString().getBytes(StandardCharsets.UTF_8)));
    }

    @Override
    public Map<String, Boolean> unsubscribeScriptHashes(Transport transport, Set<String> scriptHashes) {
        //No server-side subscriptions to release.
        Map<String, Boolean> result = new HashMap<>();
        for(String scriptHash : scriptHashes) {
            result.put(scriptHash, Boolean.TRUE);
        }
        return result;
    }

    @Override
    public Map<Integer, String> getBlockHeaders(Transport transport, Wallet wallet, Set<Integer> blockHeights) {
        //ElectrumServer.getTransactions dates every confirmed transaction from its block header, and before this
        //returned real headers it marked every confirmed transaction on an Esplora backend unfetchable - so no
        //Esplora wallet could load a confirmed receive. Both dialects serve /block-height/:h and /block/:hash/header.
        //A header is used only if it hashes to the block hash the server gave for that height. Heights that fail
        //are left out; ElectrumServer keeps those transactions with no date rather than dropping them.
        Map<Integer, String> headers = new LinkedHashMap<>();
        if(headerRoutes.isSkipped(System.currentTimeMillis())) {
            return headers;
        }

        for(Integer height : blockHeights) {
            try {
                String blockHash = client.getBlockHash(height);
                String headerHex = client.getBlockHeaderHex(blockHash);
                headerRoutes.answered();
                if(headerHex.length() < BLOCK_HEADER_HEX_LENGTH) {
                    log.warn("Esplora header for height " + height + " is too short");
                    continue;
                }

                //Only the 80-byte header: some instances append the AuxPoW (merge-mining) data
                String header = headerHex.substring(0, BLOCK_HEADER_HEX_LENGTH);
                Sha256Hash headerHash = Sha256Hash.wrapReversed(Sha256Hash.hashTwice(Utils.hexToBytes(header)));
                if(!headerHash.toString().equalsIgnoreCase(blockHash)) {
                    log.warn("Esplora header for height " + height + " does not hash to block " + blockHash);
                    continue;
                }

                headers.put(height, header);
            } catch(EsploraException e) {
                log.debug("Could not retrieve header for height " + height, e);
                if(e.getStatus() == 404 && headerRoutes.notFound(System.currentTimeMillis())) {
                    log.debug("The server has not served a block header, so it is not asked for one for a while");
                    break;
                }
            }
        }

        return headers;
    }

    //Whether this server serves block headers by height at all
    private final HeaderRoutes headerRoutes = new HeaderRoutes();

    /**
     * Notes a server that has no routes for a block header by height (peppool.space has neither /block-height nor /block/:hash/header), so that
     * it is not asked for one on every block and for every transaction: each request is one of the few a minute such a server allows. A server
     * that has never served a header and answers that there is none (HTTP 404) twice in a row is not asked again for half an hour. One that has
     * served a header is always asked, since its 404 is then about that height.
     */
    static final class HeaderRoutes {
        static final int NOT_FOUND_LIMIT = 2;
        static final long SKIP_MILLIS = 30 * 60 * 1000;

        private boolean served;
        private int notFound;
        private long skippedUntilMillis;

        synchronized boolean isSkipped(long nowMillis) {
            return !served && nowMillis < skippedUntilMillis;
        }

        synchronized void answered() {
            served = true;
            notFound = 0;
        }

        /** The server answered that there is no such thing. Returns whether it is now left alone for a while. */
        synchronized boolean notFound(long nowMillis) {
            if(served) {
                return false;
            }

            if(++notFound >= NOT_FOUND_LIMIT) {
                notFound = 0;
                skippedUntilMillis = nowMillis + SKIP_MILLIS;
                return true;
            }

            return false;
        }
    }

    private static final int BLOCK_HEADER_HEX_LENGTH = 160;

    /**
     * The block time of a confirmed transaction from its status, for servers that serve no headers (peppool.space
     * has no /block-height or /block/:hash/header routes, but its /tx/:txid status carries block_time). Null when
     * unconfirmed or unavailable.
     */
    public java.util.Date getBlockDate(String txid) {
        try {
            long blockTime = client.getTransaction(txid).getBlockTime();
            return blockTime > 0 ? new java.util.Date(blockTime * 1000L) : null;
        } catch(EsploraException e) {
            log.debug("Could not retrieve block time for " + txid, e);
            return null;
        }
    }

    @Override
    public Map<Integer, BlockStats> getBlockStats(Transport transport, Set<Integer> blockHeights) {
        return Collections.emptyMap();
    }

    @Override
    public Map<String, String> getTransactions(Transport transport, Wallet wallet, Set<String> txids) {
        Map<String, String> result = new LinkedHashMap<>();
        for(String txid : txids) {
            try {
                result.put(txid, client.getTransactionHex(txid));
            } catch(EsploraException e) {
                //An instance that answers but has no such transaction (Esplora answers 404, or 400 for a txid it will not look up) is answered as an
                //Electrum server answers one it cannot return, with the error marker, so the caller leaves out only what needed that transaction.
                //Anything else, a failed connection above all, still fails the request
                if(e.getStatus() == 404 || e.getStatus() == 400) {
                    log.warn("Server has no transaction " + txid + " (HTTP " + e.getStatus() + ")");
                    result.put(txid, Sha256Hash.ZERO_HASH.toString());
                } else {
                    throw new ElectrumServerRpcException("Failed to retrieve transaction " + txid, e);
                }
            }
        }
        return result;
    }

    @Override
    public Map<String, VerboseTransaction> getVerboseTransactions(Transport transport, Set<String> txids, String scriptHash) {
        Map<String, VerboseTransaction> result = new LinkedHashMap<>();
        int tipHeight;
        try {
            tipHeight = client.getTipHeight();
        } catch(EsploraException e) {
            throw new ElectrumServerRpcException("Could not retrieve chain tip", e);
        }

        for(String txid : txids) {
            try {
                EsploraClient.EsploraTransaction tx = client.getTransaction(txid);
                VerboseTransaction verbose = new VerboseTransaction();
                verbose.txid = txid;
                verbose.hash = txid;
                verbose.hex = client.getTransactionHex(txid);
                verbose.blocktime = tx.getBlockTime();
                verbose.blockhash = tx.status() != null ? tx.status().block_hash() : null;
                verbose.confirmations = tx.isConfirmed() ? (tipHeight - tx.getHeight() + 1) : 0;
                result.put(txid, verbose);
            } catch(EsploraException e) {
                throw new ElectrumServerRpcException("Failed to retrieve transaction " + txid, e);
            }
        }
        return result;
    }

    @Override
    public Map<Integer, Double> getFeeEstimates(Transport transport, List<Integer> targetBlocks) {
        //Esplora reports sat/vB; the Electrum protocol (and Sparrow) expect BTC/kB.
        Map<Integer, Double> satPerVb = client.getFeeEstimates();
        //Floored at the chain's recommended rate, which is also its miners' blockmintxfee: these instances
        //report Bitcoin-scale rates (peppool.space advertises 1 sat/vB against a chain whose own mempool
        //runs at ~1000), and a transaction built under blockmintxfee relays but is never mined.
        double minimum = coin.getRecommendedFeeRate();
        Map<Integer, Double> btcPerKb = new TreeMap<>();
        for(Integer target : targetBlocks) {
            Double rate = nearestEstimate(satPerVb, target);
            btcPerKb.put(target, toBtcPerKb(rate == null ? minimum : Math.max(rate, minimum)));
        }
        return btcPerKb;
    }

    private Double nearestEstimate(Map<Integer, Double> satPerVb, int target) {
        if(satPerVb.isEmpty()) {
            return null;
        }
        //Use the estimate for the closest available target at or below the requested one, else the coarsest.
        Double best = null;
        int bestTarget = Integer.MIN_VALUE;
        for(Map.Entry<Integer, Double> entry : satPerVb.entrySet()) {
            if(entry.getKey() <= target && entry.getKey() > bestTarget) {
                bestTarget = entry.getKey();
                best = entry.getValue();
            }
        }
        return best != null ? best : Collections.max(satPerVb.entrySet(), Map.Entry.comparingByKey()).getValue();
    }

    @Override
    public Map<Double, Long> getFeeRateHistogram(Transport transport) {
        return Collections.emptyMap();
    }

    @Override
    public Double getMinimumRelayFee(Transport transport) {
        //Esplora has no relayfee route, so the chain's own DEFAULT_MIN_RELAY_TX_FEE stands in. This is a
        //hundred times Bitcoin's floor on the Dogecoin-derived chains.
        return toBtcPerKb(coin.getMinRelayFeeRate());
    }

    @Override
    public String broadcastTransaction(Transport transport, String txHex) {
        try {
            return client.broadcast(txHex);
        } catch(EsploraException e) {
            throw new ElectrumServerRpcException(e.getMessage(), e);
        }
    }

    @Override
    public long getIdCounterValue() {
        return 0;
    }

    /**
     * Maps each derived node's derivation path to its address, so a scripthash-keyed request (keyed by
     * path) can be answered by an address query. Null-safe on a null wallet.
     */
    private Map<String, String> getPathAddresses(Wallet wallet) {
        Map<String, String> pathAddresses = new HashMap<>();
        if(wallet == null) {
            return pathAddresses;
        }

        for(WalletNode purposeNode : wallet.getPurposeNodes()) {
            for(WalletNode addressNode : purposeNode.getChildren()) {
                if(addressNode.getAddress() != null) {
                    pathAddresses.put(addressNode.getDerivationPath(), addressNode.getAddress().toString());
                }
            }
        }

        return pathAddresses;
    }

    @Override
    public SilentPaymentsSubscription subscribeSilentPayments(Transport transport, Wallet wallet, String scanPrivKeyHex, String spendPubKeyHex, Object start, int[] labels) {
        throw new UnsupportedMethodException("blockchain.silentpayments.subscribe", null);
    }

    @Override
    public String unsubscribeSilentPayments(Transport transport, String scanPrivKeyHex, String spendPubKeyHex) {
        throw new UnsupportedMethodException("blockchain.silentpayments.unsubscribe", null);
    }

    //Header and merkle verification is off for every coin (Network.supportsHeaderVerification), so these are never asked of an Esplora server
    @Override
    public Map<String, TransactionMerkleProof> getTransactionMerkleProofs(Transport transport, Wallet wallet, Collection<BlockTransactionHash> references) {
        throw new UnsupportedMethodException("blockchain.transaction.get_merkle", null);
    }

    @Override
    public ServerFeatures getServerFeatures(Transport transport) {
        throw new UnsupportedMethodException("server.features", null);
    }

    @Override
    public BlockHeaders getBlockHeadersChunk(Transport transport, int startHeight, int count) {
        throw new UnsupportedMethodException("blockchain.block.headers", null);
    }

    @Override
    public Map<Integer, BlockHeaders> getBlockHeadersChunks(Transport transport, Map<Integer, Integer> startHeightCounts) {
        throw new UnsupportedMethodException("blockchain.block.headers", null);
    }

    /** The hash of the block at a height on the server's best chain. */
    public String getBlockHash(int height) throws EsploraException {
        return client.getBlockHash(height);
    }

    /** One page of a block's transactions, starting at an index. */
    public interface BlockPages {
        List<EsploraClient.EsploraTransaction> page(int startIndex) throws EsploraException;
    }

    /**
     * The fees of a block's non-coinbase transactions in block order, or null when the server has no block routes
     * (peppool.space answers them 404).
     */
    public List<com.sparrowwallet.drongo.ordinals.track.BlockFee> getBlockFees(String blockHash) throws EsploraException {
        int count;
        try {
            count = client.getBlockTxCount(blockHash);
        } catch(EsploraException e) {
            if(e.getStatus() == 404) {
                return null;
            }
            throw e;
        }
        return blockFees(count, start -> client.getBlockTxs(blockHash, start));
    }

    /**
     * Reads pages of 25 from index 0 while the start is below the block's count, and lists every transaction after the
     * coinbase with its fee. A page short of the count, or a transaction without a fee, refuses the whole block: a
     * partial list would misplace the fee units that follow.
     */
    public static List<com.sparrowwallet.drongo.ordinals.track.BlockFee> blockFees(int txCount, BlockPages pages) throws EsploraException {
        List<EsploraClient.EsploraTransaction> all = new ArrayList<>();
        for(int start = 0; start < txCount; start += 25) {
            List<EsploraClient.EsploraTransaction> page = pages.page(start);
            if(page == null || page.isEmpty()) {
                break;
            }
            all.addAll(page);
        }
        if(all.size() != txCount) {
            throw new EsploraException("The server listed " + all.size() + " of the block's " + txCount + " transactions");
        }
        List<com.sparrowwallet.drongo.ordinals.track.BlockFee> fees = new ArrayList<>();
        for(int i = 1; i < all.size(); i++) {
            EsploraClient.EsploraTransaction tx = all.get(i);
            if(tx.fee() == null || tx.fee() < 0 || tx.txid() == null) {
                throw new EsploraException("The server gave no fee for block transaction " + i);
            }
            fees.add(new com.sparrowwallet.drongo.ordinals.track.BlockFee(Sha256Hash.wrap(tx.txid()), tx.fee()));
        }
        return fees;
    }
}
