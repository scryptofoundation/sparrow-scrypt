package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyPurpose;
import com.sparrowwallet.drongo.wallet.Wallet;
import com.sparrowwallet.drongo.wallet.WalletNode;
import com.sparrowwallet.sparrow.net.ElectrumServer;

import java.util.ArrayList;
import java.util.List;

/**
 * Used to notify that a wallet node (identified by it's script hash) has been updated on the blockchain.
 * Does not extend WalletChangedEvent as the wallet is not known when this is fired.
 */
public class WalletNodeHistoryChangedEvent {
    private final String scriptHash;
    private final String status;
    private final Coin coin;

    public WalletNodeHistoryChangedEvent(String scriptHash, Coin coin) {
        this(scriptHash, null, coin);
    }

    public WalletNodeHistoryChangedEvent(String scriptHash, String status, Coin coin) {
        this.scriptHash = scriptHash;
        this.status = status;
        this.coin = coin;
    }

    /**
     * The node of this wallet the event is for, or null. A script hash is not unique to a chain (a Legacy script is the same bytes on every one of
     * these coins, so a key used on two of them has one script hash), and only a wallet of the event's coin is matched.
     */
    public WalletNode getWalletNode(Wallet wallet) {
        //An event with no coin is matched by script hash alone, as every event was before they carried one
        if(coin != null && coin != wallet.getCoin()) {
            return null;
        }

        WalletNode changedNode = getNode(wallet);
        if(changedNode != null) {
            return changedNode;
        }

        for(Wallet childWallet : wallet.getChildWallets()) {
            if(childWallet.isNested()) {
                changedNode = getNode(childWallet);
                if(changedNode != null) {
                    return changedNode;
                }
            }
        }

        Wallet notificationWallet = wallet.getNotificationWallet();
        if(notificationWallet != null) {
            WalletNode notificationNode = notificationWallet.getNode(KeyPurpose.NOTIFICATION);
            if(ElectrumServer.getScriptHash(notificationNode).equals(scriptHash)) {
                return notificationNode;
            }
        }

        return null;
    }

    private WalletNode getNode(Wallet wallet) {
        for(KeyPurpose keyPurpose : KeyPurpose.DEFAULT_PURPOSES) {
            WalletNode changedNode = getWalletNode(wallet, keyPurpose);
            if(changedNode != null) {
                return changedNode;
            }
        }

        return null;
    }

    private WalletNode getWalletNode(Wallet wallet, KeyPurpose keyPurpose) {
        WalletNode purposeNode = wallet.getNode(keyPurpose);
        for(WalletNode addressNode : new ArrayList<>(purposeNode.getChildren())) {
            if(ElectrumServer.getScriptHash(addressNode).equals(scriptHash)) {
                return addressNode;
            }
        }

        return null;
    }

    public String getScriptHash() {
        return scriptHash;
    }

    /**
     * The coin of the connection that reported the change. Null only where the transport was opened by a caller with no coin scope, which leaves
     * its subscription service without one.
     */
    public Coin getCoin() {
        return coin;
    }

    public String getStatus() {
        return status;
    }
}
