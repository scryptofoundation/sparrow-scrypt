package com.sparrowwallet.sparrow;

import com.sparrowwallet.sparrow.event.StatusEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the status bar says while a web server that limits requests is left alone. A wallet loading from it stands still for that long, and with
 * nothing said it looks hung.
 */
public class LimitedServerStatusTest {
    @Test
    public void theStatusNamesTheServerAndTheWait() {
        assertEquals("peppool.space is limiting requests, waiting 55 seconds before asking again", AppServices.limitedServerStatus("peppool.space", 55_000));
        assertEquals("peppool.space is limiting requests, waiting 1 second before asking again", AppServices.limitedServerStatus("peppool.space", 1_000));
        assertEquals("peppool.space is limiting requests, waiting 1 second before asking again", AppServices.limitedServerStatus("peppool.space", 200));
    }

    @Test
    public void theStatusIsShownForAsLongAsTheWaitLasts() {
        assertEquals(55, AppServices.limitedServerStatusSecs(55_000));
        //No shorter than any other status, and not for ever
        assertEquals(StatusEvent.DEFAULT_SHOW_DURATION_SECS, AppServices.limitedServerStatusSecs(3_000));
        assertEquals(120, AppServices.limitedServerStatusSecs(600_000));
    }

    @Test
    public void onlyTheServerOfTheCoinInFrontIsSpokenOf() {
        //The Pepecoin tab is in front and its server is the one being left alone
        assertTrue(AppServices.isServerHost("https://peppool.space/api", "peppool.space"));
        //Another coin is in front: its wallets are not waiting on that server
        assertFalse(AppServices.isServerHost("ssl://electrum1.cipig.net:20063", "peppool.space"));
        assertFalse(AppServices.isServerHost("https://api.nintondo.io", "peppool.space"));
        //A port is part of the name
        assertTrue(AppServices.isServerHost("http://127.0.0.1:3001/api", "127.0.0.1:3001"));
        assertFalse(AppServices.isServerHost("http://127.0.0.1:3002/api", "127.0.0.1:3001"));
        assertFalse(AppServices.isServerHost(null, "peppool.space"));
    }
}
