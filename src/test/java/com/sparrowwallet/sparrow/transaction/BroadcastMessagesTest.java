package com.sparrowwallet.sparrow.transaction;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class BroadcastMessagesTest {
    @Test
    public void unknownResult() {
        Assertions.assertEquals("It is not known whether this transaction was sent. It may have gone out. You can broadcast this same transaction again, that cannot pay twice. " +
                "Do not create a new payment before you have checked the wallet's transactions and a block explorer. Details are in the log (Help > Show Log File).",
                BroadcastMessages.unknown(false));
    }

    @Test
    public void privatePaymentIsNotLookedUpInAnExplorer() {
        for(String message : new String[] {BroadcastMessages.unknown(true), BroadcastMessages.timeout("Not seen.", true)}) {
            Assertions.assertTrue(message.contains("before you have checked the wallet's transactions and asked the receiver."), message);
            Assertions.assertFalse(message.contains("explorer"), message);
        }
    }

    @Test
    public void timeoutAfterAnAcceptedBroadcast() {
        Assertions.assertEquals("Not seen. You can broadcast this same transaction again. Do not create a new payment for it before you have checked the wallet's transactions and a block explorer.",
                BroadcastMessages.timeout("Not seen.", false));
    }

    @Test
    public void refusalNamesAnEarlierUnknownTry() {
        Assertions.assertEquals("Too low.", BroadcastMessages.refused("Too low.", false));
        Assertions.assertEquals("Too low.\n\nAn earlier try may still have gone out.", BroadcastMessages.refused("Too low.", true));
    }
}
