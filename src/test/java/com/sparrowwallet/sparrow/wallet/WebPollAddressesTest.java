package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.policy.Policy;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.protocol.ScriptType;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.wallet.BlockTransactionHashIndex;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.drongo.wallet.MnemonicException;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.drongo.wallet.WalletNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which addresses a wallet asks of when it polls a web server that allows few requests a minute: every time those that can change at any
 * moment, and the others a few at a time, so that a poll costs a handful of requests where asking of every address costs some forty, and
 * every address is still asked of within a bounded number of polls.
 */
public class WebPollAddressesTest {
    private static final int CONFIRMED = 1_331_000;

    private Coin scope;

    @BeforeEach
    public void setUp() {
        scope = Coin.beginScope(Coin.PEPECOIN);
    }

    @AfterEach
    public void tearDown() {
        Coin.endScope(scope);
    }

    @Test
    public void anIdleWalletIsAskedOfItsNextUnusedAddressesAndAFewOthers() throws Exception {
        Wallet wallet = wallet();
        WebPollAddresses.Selection selection = WebPollAddresses.select(wallet, 0);

        assertEquals(List.of(receive(wallet, 0), receive(wallet, 1), receive(wallet, 2), change(wallet, 0), change(wallet, 1)), selection.always());
        assertEquals(WebPollAddresses.OTHERS_PER_POLL, selection.inTurn().size());
        //Nine requests where asking of every address takes forty, and the server allows fifteen a minute to everything the app asks it
        assertEquals(9, selection.all().size());
        assertTrue(selection.all().size() < nodes(wallet).size() / 4);
    }

    @Test
    public void anAddressHoldingCoinsIsAskedOfEveryTime() throws Exception {
        Wallet wallet = wallet();
        //Paid long ago and never spent: the same wallet on a phone may spend it at any moment
        receive(wallet, 7).getTransactionOutputs().add(output(1, CONFIRMED, null));

        for(int cursor = 0; cursor < 40; cursor++) {
            assertTrue(WebPollAddresses.select(wallet, cursor).always().contains(receive(wallet, 7)));
        }
    }

    @Test
    public void anAddressWithAnUnconfirmedTransactionIsAskedOfEveryTime() throws Exception {
        Wallet wallet = wallet();
        //Received and not confirmed yet
        receive(wallet, 4).getTransactionOutputs().add(output(1, 0, null));
        //Spent by a transaction that is not confirmed yet: asking is what shows the payment sent confirming
        receive(wallet, 5).getTransactionOutputs().add(output(2, CONFIRMED, output(3, 0, null)));

        WebPollAddresses.Selection selection = WebPollAddresses.select(wallet, 0);
        assertTrue(selection.always().contains(receive(wallet, 4)));
        assertTrue(selection.always().contains(receive(wallet, 5)));
    }

    @Test
    public void anAddressUsedAndEmptiedWaitsItsTurn() throws Exception {
        Wallet wallet = wallet();
        //Received, spent, and both confirmed: it changes only if it is paid again
        receive(wallet, 0).getTransactionOutputs().add(output(1, CONFIRMED, output(2, CONFIRMED + 10, null)));
        assertFalse(WebPollAddresses.canChangeAtAnyMoment(receive(wallet, 0)));

        WebPollAddresses.Selection selection = WebPollAddresses.select(wallet, 0);
        assertFalse(selection.always().contains(receive(wallet, 0)));
        //The next unused addresses are counted past it
        assertTrue(selection.always().containsAll(List.of(receive(wallet, 1), receive(wallet, 2), receive(wallet, 3))));
        assertFalse(selection.always().contains(receive(wallet, 4)));
    }

    @Test
    public void everyOtherAddressIsAskedOfWithinABoundedNumberOfPolls() throws Exception {
        Wallet wallet = wallet();
        receive(wallet, 0).getTransactionOutputs().add(output(1, CONFIRMED, output(2, CONFIRMED + 10, null)));
        receive(wallet, 1).getTransactionOutputs().add(output(3, CONFIRMED, null));

        WebPollAddresses.Selection first = WebPollAddresses.select(wallet, 0);
        Set<WalletNode> others = new HashSet<>(nodes(wallet));
        others.removeAll(first.always());

        Set<WalletNode> askedOf = new HashSet<>();
        int cursor = 0;
        int polls = WebPollAddresses.pollsToAskOfAll(first.always().size(), others.size());
        for(int poll = 0; poll < polls; poll++) {
            WebPollAddresses.Selection selection = WebPollAddresses.select(wallet, cursor);
            assertEquals(first.always(), selection.always());
            askedOf.addAll(selection.inTurn());
            cursor = selection.nextCursor();
        }

        assertEquals(others, askedOf, "a payment to any other address shows within " + polls + " polls");
        //With a block a minute and the coin in front, that is some nine minutes
        assertTrue(polls <= 10, "polls " + polls);
    }

    @Test
    public void aPollOfAWalletInUseStaysWithinWhatTheServerAllowsInAMinute() throws Exception {
        Wallet wallet = wallet();
        //Coins on three addresses and a payment on its way out
        for(int index = 0; index < 3; index++) {
            receive(wallet, index).getTransactionOutputs().add(output(index + 1, CONFIRMED, null));
        }
        change(wallet, 0).getTransactionOutputs().add(output(9, 0, null));

        WebPollAddresses.Selection selection = WebPollAddresses.select(wallet, 0);
        //Nine that can change at any moment, so one of the others at a time: ten requests of the fifteen a minute
        assertEquals(9, selection.always().size());
        assertEquals(1, selection.inTurn().size());
        assertEquals(WebPollAddresses.POLL_BUDGET, selection.all().size());
    }

    @Test
    public void aWalletWithCoinsOnManyAddressesAsksOfAllOfThemAndStillTakesItsTurnThroughTheOthers() throws Exception {
        Wallet wallet = wallet();
        for(int index = 0; index < 15; index++) {
            receive(wallet, index).getTransactionOutputs().add(output(index + 1, CONFIRMED, null));
        }

        WebPollAddresses.Selection selection = WebPollAddresses.select(wallet, 0);
        //More than the budget, and none of them can be left out: a coin spent elsewhere has to show
        assertTrue(selection.always().size() > WebPollAddresses.POLL_BUDGET);
        assertEquals(1, selection.inTurn().size(), "the others are still asked of, one at a time");
        assertEquals(1, selection.nextCursor());
    }

    @Test
    public void aCursorPastTheEndStartsTheTurnAgain() throws Exception {
        Wallet wallet = wallet();
        WebPollAddresses.Selection selection = WebPollAddresses.select(wallet, 1_000_003);
        assertEquals(WebPollAddresses.OTHERS_PER_POLL, selection.inTurn().size());
        assertEquals(WebPollAddresses.OTHERS_PER_POLL, new HashSet<>(selection.inTurn()).size());
    }

    private static BlockTransactionHashIndex output(int id, int height, BlockTransactionHashIndex spentBy) {
        return new BlockTransactionHashIndex(Sha256Hash.of(new byte[] {(byte)id}), height, new Date(), 0L, 0, 1_000_000L, spentBy);
    }

    private static WalletNode receive(Wallet wallet, int index) {
        return node(wallet, KeyPurpose.RECEIVE, index);
    }

    private static WalletNode change(Wallet wallet, int index) {
        return node(wallet, KeyPurpose.CHANGE, index);
    }

    private static WalletNode node(Wallet wallet, KeyPurpose keyPurpose, int index) {
        return wallet.getNode(keyPurpose).getChildren().stream().filter(node -> node.getIndex() == index).findFirst().orElseThrow();
    }

    private static List<WalletNode> nodes(Wallet wallet) {
        List<WalletNode> nodes = new ArrayList<>(wallet.getNode(KeyPurpose.RECEIVE).getChildren());
        nodes.addAll(wallet.getNode(KeyPurpose.CHANGE).getChildren());
        nodes.sort(Comparator.comparing(WalletNode::getDerivationPath));
        return nodes;
    }

    private static Wallet wallet() throws MnemonicException {
        Wallet wallet = new Wallet("poll");
        wallet.setCoin(Coin.PEPECOIN);
        wallet.setPolicyType(PolicyType.SINGLE_HD);
        wallet.setScriptType(ScriptType.P2PKH);
        DeterministicSeed seed = new DeterministicSeed(Utils.hexToBytes(String.format("%032x", 1)), "", 0);
        Keystore keystore = Keystore.fromSeed(seed, PolicyType.SINGLE_HD, ScriptType.P2PKH.getDefaultDerivation());
        keystore.setLabel("Keystore");
        wallet.getKeystores().add(keystore);
        wallet.setDefaultPolicy(Policy.getPolicy(PolicyType.SINGLE_HD, ScriptType.P2PKH, wallet.getKeystores(), null));
        wallet.getNode(KeyPurpose.RECEIVE).fillToIndex(19);
        wallet.getNode(KeyPurpose.CHANGE).fillToIndex(19);
        return wallet;
    }
}
