package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.sparrow.event.WalletHistoryFailedEvent;
import com.sparrowwallet.sparrow.io.Config;
import com.sparrowwallet.sparrow.io.Server;
import com.sparrowwallet.sparrow.net.PublicElectrumServer;
import com.sparrowwallet.sparrow.net.ServerException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What is done when a connection or a wallet's history fails is done for the coin that failed, which the failure names. The coin in front is
 * never the one whose public server is dropped or whose settings are read for it, unless it is the coin that failed.
 */
@ExtendWith(TestCoinScope.class)
public class CoinFailureHandlingTest {
    @BeforeEach
    public void setUp() {
        Network.set(Network.MAINNET);
    }

    @AfterEach
    public void tearDown() {
        Network.set(null);
    }

    /** A coin other than the focused one, with several public servers to change between */
    private static Coin otherCoin() {
        return Coin.getGlobal() == Coin.DOGECOIN ? Coin.LITECOIN : Coin.DOGECOIN;
    }

    @Test
    public void thePublicServerOfTheFailedCoinIsChangedAndNotThatOfTheCoinInFront() {
        Coin failed = otherCoin();
        Server focusedBefore = Config.get().getPublicElectrumServer();
        Server failedBefore = AppServices.forCoin(failed, () -> Config.get().getPublicElectrumServer());

        try {
            assertTrue(AppServices.changePublicServer(failed, List.of(PolicyType.SINGLE_HD)));

            Server failedAfter = AppServices.forCoin(failed, () -> Config.get().getPublicElectrumServer());
            assertNotEquals(failedBefore, failedAfter);
            //Another server of the failed coin's own list, not one of the focused coin's
            List<Server> failedCoinServers = AppServices.forCoin(failed, () -> PublicElectrumServer.getServers().stream().map(PublicElectrumServer::getServer).toList());
            assertTrue(failedCoinServers.contains(failedAfter));

            assertEquals(focusedBefore, Config.get().getPublicElectrumServer());
        } finally {
            AppServices.forCoin(failed, () -> {
                Config.get().setPublicElectrumServer(failedBefore);
                return null;
            });
        }
    }

    @Test
    public void noServerIsChangedWhereNoneOfTheCoinCanServeItsWallets() {
        Coin failed = otherCoin();
        Server failedBefore = AppServices.forCoin(failed, () -> Config.get().getPublicElectrumServer());

        //No public server serves silent payments wallets
        assertFalse(AppServices.changePublicServer(failed, List.of(PolicyType.SINGLE_SP)));
        assertEquals(failedBefore, AppServices.forCoin(failed, () -> Config.get().getPublicElectrumServer()));
    }

    /**
     * A public server is chosen for the wallets it will serve, which are those of its own coin. A silent payments wallet of another coin, which
     * no public server can serve, does not leave this coin without one.
     */
    @Test
    public void aPublicServerNeedOnlyServeTheOpenWalletsOfItsOwnCoin() {
        Wallet litecoinSilentPayments = wallet(Coin.LITECOIN, PolicyType.SINGLE_SP);
        Wallet dogecoinMultisig = wallet(Coin.DOGECOIN, PolicyType.MULTI_HD);
        List<Wallet> openWallets = List.of(litecoinSilentPayments, dogecoinMultisig);

        assertEquals(List.of(PolicyType.MULTI_HD), AppServices.publicServerPolicyTypes(openWallets, Coin.DOGECOIN));
        assertEquals(List.of(PolicyType.SINGLE_SP), AppServices.publicServerPolicyTypes(openWallets, Coin.LITECOIN));
        //A coin with no open wallet is served as a single signature wallet would be
        assertEquals(List.of(PolicyType.SINGLE_HD), AppServices.publicServerPolicyTypes(openWallets, Coin.DINGOCOIN));
    }

    @Test
    public void aFailedHistoryIsOfTheCoinTheEventNamesOrElseTheWallets() {
        Wallet wallet = wallet(Coin.DOGECOIN, PolicyType.SINGLE_HD);
        assertEquals(Coin.DINGOCOIN, AppServices.historyFailedCoin(new WalletHistoryFailedEvent(wallet, new ServerException("Failed to subscribe"), Coin.DINGOCOIN)));
        assertEquals(Coin.DOGECOIN, AppServices.historyFailedCoin(new WalletHistoryFailedEvent(wallet, new ServerException("Failed to subscribe"), null)));
        assertNull(AppServices.historyFailedCoin(new WalletHistoryFailedEvent(null, new ServerException("Failed to subscribe"), null)));
    }

    /** No connection event has named this coin in a test, so it is not connected, whatever the app's one connection is doing */
    @Test
    public void aCoinNoConnectionEventHasNamedIsNotConnected() {
        assertFalse(AppServices.isConnected(Coin.JUNKCOIN));
        assertFalse(AppServices.isConnected((Coin)null));
        assertEquals(CoinConnectionState.NOT_CONNECTED, AppServices.getConnectionState(Coin.JUNKCOIN));
    }

    /**
     * The proxy is left for the app's own Tor only where it was the proxy that failed, the user lets the app switch, and the failed coin's server
     * is an onion address. The last is asked of the coin that failed: the focused coin's server being an onion address says nothing about it.
     */
    @Test
    public void theProxyIsLeftForTorOnlyWhereItFailedForAnOnionServer() {
        assertTrue(AppServices.fallsBackToTor(true, true, true, true));
        assertFalse(AppServices.fallsBackToTor(false, true, true, true));
        assertFalse(AppServices.fallsBackToTor(true, false, true, true));
        assertFalse(AppServices.fallsBackToTor(true, true, false, true));
        assertFalse(AppServices.fallsBackToTor(true, true, true, false));
    }

    /** A setting is read as the given coin and the thread is left scoped as it was, also where the read fails */
    @Test
    public void aSettingIsReadUnderTheScopeOfTheCoinAndTheScopeIsRestored() {
        Coin scopedBefore = Coin.getScoped();
        Coin other = otherCoin();

        assertEquals(other, AppServices.forCoin(other, Coin::get));
        assertEquals(scopedBefore, Coin.getScoped());

        try {
            AppServices.forCoin(other, () -> {
                throw new IllegalStateException("read failed");
            });
        } catch(IllegalStateException e) {
            assertEquals("read failed", e.getMessage());
        }
        assertEquals(scopedBefore, Coin.getScoped());

        //With no coin the read is made as the caller stands
        assertEquals(Coin.get(), AppServices.forCoin(null, Coin::get));
    }

    /** These chains are on different fee scales, so a fee set for a wallet is taken from its own coin whatever coin is in front */
    @Test
    public void theFeeScaleIsTheGivenCoinsAndNotTheFocusedCoins() {
        assertEquals(Coin.DOGECOIN.getFallbackFeeRate(Network.MAINNET), AppServices.getFallbackFeeRate(Coin.DOGECOIN));
        assertEquals(Coin.LITECOIN.getFallbackFeeRate(Network.MAINNET), AppServices.getFallbackFeeRate(Coin.LITECOIN));

        //Litecoin keeps Bitcoin's range, the others reach higher
        assertTrue(AppServices.getLongFeeRatesRange(Coin.DOGECOIN).getLast() > AppServices.getLongFeeRatesRange(Coin.LITECOIN).getLast());
        assertTrue(AppServices.getFeeRatesRange(Coin.DOGECOIN).getLast() > AppServices.getFeeRatesRange(Coin.LITECOIN).getLast());
    }

    /** Until a coin's server has reported rates, its default is its own fallback rate, and so is its next block rate */
    @Test
    public void aCoinWithoutReportedRatesDefaultsToItsOwnFallbackRate() {
        Coin coin = Coin.JUNKCOIN;
        assertNull(AppServices.getTargetBlockFeeRates(coin));
        assertEquals(coin.getFallbackFeeRate(Network.MAINNET), AppServices.getDefaultFeeRate(coin));
        assertEquals(AppServices.getDefaultFeeRate(coin), AppServices.getNextBlockMedianFeeRate(coin));
    }

    private static Wallet wallet(Coin coin, PolicyType policyType) {
        Wallet wallet = new Wallet();
        wallet.setCoin(coin);
        wallet.setPolicyType(policyType);
        return wallet;
    }
}
