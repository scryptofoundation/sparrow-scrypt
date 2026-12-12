package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.wallet.BlockTransactionHashIndex;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.drongo.wallet.WalletNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Which of a wallet's addresses a poll of a web (Esplora) server asks of, where the server allows only a few requests a minute. Asking of
 * every address takes one request each, some forty for an ordinary wallet, and peppool.space allows fifteen a minute to everything the app
 * asks it: a poll of every address takes minutes, stands still while the server refuses, and leaves nothing for a payment to be sent with.
 * <p>
 * So a poll asks every time of the addresses that can change at any moment:
 * <ul>
 * <li>one holding coins, which the same wallet on another device may spend;</li>
 * <li>one with a transaction that is not confirmed yet, received or sent, which is what shows it confirming;</li>
 * <li>the next few unused receive and change addresses, where the next payment and the next change arrive.</li>
 * </ul>
 * and of a few of the others in turn, so that every address is still asked of within a bounded number of polls: a payment to an address used
 * before and since emptied, or to one further ahead than the next few, shows then. A server that pushes, and a web server that has shown no
 * limit, are asked of every address as before.
 * <p>
 * Pure: it reads the wallet and says which nodes, and the form does the asking.
 */
final class WebPollAddresses {
    //The next unused addresses asked of on every poll. A wallet hands out its first unused receive address, and gives change to its first
    //unused change address: a few more are asked of for one handed out ahead of the first, or used by another device since the last poll
    static final int UNUSED_RECEIVE = 3;
    static final int UNUSED_CHANGE = 2;
    //The other addresses asked of on each poll, in turn. With the above this keeps an idle wallet's poll under ten requests
    static final int OTHERS_PER_POLL = 4;
    //The requests a poll keeps to where it can: of the fifteen a minute, the connection asks for the tip and the fees, and a payment being
    //sent needs one. A wallet with many addresses holding coins asks of all of those regardless, and then of one other at a time
    static final int POLL_BUDGET = 10;

    private WebPollAddresses() {
    }

    /**
     * @param always the addresses asked of on every poll
     * @param inTurn the others asked of on this poll
     * @param nextCursor where the turn has got to, for the next poll
     */
    record Selection(List<WalletNode> always, List<WalletNode> inTurn, int nextCursor) {
        List<WalletNode> all() {
            List<WalletNode> all = new ArrayList<>(always);
            all.addAll(inTurn);
            return all;
        }
    }

    /**
     * The addresses a poll asks of.
     *
     * @param cursor where the turn through the other addresses had got to: the nextCursor of the last selection, or zero
     */
    static Selection select(Wallet wallet, int cursor) {
        List<WalletNode> always = new ArrayList<>();
        List<WalletNode> others = new ArrayList<>();
        for(KeyPurpose keyPurpose : List.of(KeyPurpose.RECEIVE, KeyPurpose.CHANGE)) {
            List<WalletNode> nodes = new ArrayList<>(wallet.getNode(keyPurpose).getChildren());
            nodes.sort(Comparator.comparingInt(WalletNode::getIndex));
            int unusedLeft = keyPurpose == KeyPurpose.RECEIVE ? UNUSED_RECEIVE : UNUSED_CHANGE;
            for(WalletNode node : nodes) {
                if(canChangeAtAnyMoment(node)) {
                    always.add(node);
                } else if(!node.isUsed() && unusedLeft > 0) {
                    unusedLeft--;
                    always.add(node);
                } else {
                    others.add(node);
                }
            }
        }

        List<WalletNode> inTurn = new ArrayList<>();
        int start = others.isEmpty() ? 0 : Math.floorMod(cursor, others.size());
        int count = Math.min(othersPerPoll(always.size()), others.size());
        for(int i = 0; i < count; i++) {
            inTurn.add(others.get((start + i) % others.size()));
        }

        return new Selection(always, inTurn, others.isEmpty() ? 0 : (start + count) % others.size());
    }

    /**
     * Whether the address holds coins, or has a transaction that is not confirmed: an output received or its spend. A used address that holds
     * nothing and whose transactions are all confirmed changes only if it is paid again.
     */
    static boolean canChangeAtAnyMoment(WalletNode node) {
        for(BlockTransactionHashIndex output : node.getTransactionOutputs()) {
            if(!output.isSpent() || output.getHeight() <= 0 || output.getSpentBy().getHeight() <= 0) {
                return true;
            }
        }

        return false;
    }

    /** How many of the other addresses a poll asks of, given how many it asks of every time: what the budget leaves, and never none. */
    static int othersPerPoll(int always) {
        return Math.max(1, Math.min(OTHERS_PER_POLL, POLL_BUDGET - always));
    }

    /** The most polls it takes for every one of the given number of other addresses to have been asked of. */
    static int pollsToAskOfAll(int always, int others) {
        int perPoll = othersPerPoll(always);
        return others <= 0 ? 0 : (others + perPoll - 1) / perPoll;
    }
}
