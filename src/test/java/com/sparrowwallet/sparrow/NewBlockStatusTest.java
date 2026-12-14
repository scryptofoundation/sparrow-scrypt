package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * What the status bar says of a new block. With a connection per coin every open coin announces its blocks, and the status bar, which names
 * the server and the height of the coin in front, said "Updating to new block height" for each of them with nothing to tell whose it was.
 */
public class NewBlockStatusTest {
    @Test
    public void aBlockOfTheCoinInFrontIsAnnounced() {
        assertEquals("Updating to new block height 3229864", AppServices.newBlockStatus(Coin.LITECOIN, Coin.LITECOIN, 3229864));
    }

    @Test
    public void aBlockOfACoinBehindIsNotAnnouncedBesideAnotherCoinsHeight() {
        //Dingocoin's block while the Litecoin tab is in front
        assertNull(AppServices.newBlockStatus(Coin.DINGOCOIN, Coin.LITECOIN, 2877187));
        assertNull(AppServices.newBlockStatus(Coin.PEPECOIN, Coin.DOGECOIN, 1334436));
    }
}
