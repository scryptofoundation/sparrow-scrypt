package com.sparrowwallet.sparrow.event;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.protocol.BlockHeader;

public class NewBlockEvent {
    private final int height;
    private final BlockHeader blockHeader;
    private final Coin coin;

    public NewBlockEvent(int height, BlockHeader blockHeader, Coin coin) {
        this.height = height;
        this.blockHeader = blockHeader;
        this.coin = coin;
    }

    public int getHeight() {
        return height;
    }

    public BlockHeader getBlockHeader() {
        return blockHeader;
    }

    /**
     * The coin whose chain this block is on, from the connection that announced it. Null only where the transport was opened by a caller with no
     * coin scope, which leaves its subscription service without one: a handler acting for one coin's wallet then does not act.
     */
    public Coin getCoin() {
        return coin;
    }
}
