package com.sparrowwallet.sparrow.settings;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The access key field beside a server's host: it shows the key stored for the host, keeps a key typed and not yet
 * applied when the host changes, and saves only for the host being applied.
 */
public class AccessKeyEntryTest {
    private static final String KEY_A = "ssk_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private static final String KEY_B = "ssk_BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB";

    private final Map<String, String> stored = new HashMap<>();

    private AccessKeyEntry entry() {
        return new AccessKeyEntry(stored::get, (host, key) -> {
            if(key.isBlank()) {
                stored.remove(host);
            } else {
                stored.put(host, key);
            }
        });
    }

    @Test
    public void keyPastedBeforeTheHostChangesIsSavedForTheNewHostOnly() {
        stored.put("a.example", KEY_A);
        AccessKeyEntry entry = entry();
        String field = entry.shownFor("a.example", "");
        assertEquals(KEY_A, field);
        field = KEY_B;
        field = entry.shownFor("b.example", field);
        assertEquals(KEY_B, field, "a key typed and not yet applied stays when the host changes");
        assertTrue(entry.apply("b.example", field));
        assertEquals(KEY_B, stored.get("b.example"));
        assertEquals(KEY_A, stored.get("a.example"), "the previous host keeps its own key");
    }

    @Test
    public void hostChangeShowsThatHostsStoredKey() {
        stored.put("a.example", KEY_A);
        stored.put("b.example", KEY_B);
        AccessKeyEntry entry = entry();
        String field = entry.shownFor("a.example", "");
        assertEquals(KEY_A, field);
        field = entry.shownFor("b.example", field);
        assertEquals(KEY_B, field);
        field = entry.shownFor("c.example", field);
        assertEquals("", field);
        field = entry.shownFor("a.example", field);
        assertEquals(KEY_A, field);
        assertEquals(2, stored.size(), "showing saves nothing");
    }

    @Test
    public void afterApplyingTheFieldFollowsTheHostAgain() {
        stored.put("a.example", KEY_A);
        AccessKeyEntry entry = entry();
        String field = entry.shownFor("b.example", "");
        assertEquals("", field);
        field = KEY_B;
        assertTrue(entry.apply("b.example", field));
        field = entry.shownFor("a.example", field);
        assertEquals(KEY_A, field, "an applied key is no longer the user's unsaved typing");
    }

    @Test
    public void keyLoadedForOneHostIsNeverSavedForAnother() {
        stored.put("a.example", KEY_A);
        AccessKeyEntry entry = entry();
        String field = entry.shownFor("a.example", "");
        //The server changes to b.example without the field being refreshed (the port, recent servers, an alias)
        assertFalse(entry.apply("b.example", field));
        assertNull(stored.get("b.example"), "a.example's key is not stored for b.example");
        assertEquals(KEY_A, stored.get("a.example"));
        //A key the user edited since it was loaded is saved, for the host being applied only
        assertTrue(entry.apply("b.example", KEY_B));
        assertEquals(KEY_B, stored.get("b.example"));
        assertEquals(KEY_A, stored.get("a.example"));
    }

    @Test
    public void applySavesOnlyAChangeAndClearingRemoves() {
        stored.put("a.example", KEY_A);
        AccessKeyEntry entry = entry();
        assertEquals(KEY_A, entry.shownFor("a.example", ""));
        assertFalse(entry.apply("a.example", " " + KEY_A + " "), "the same key is no change");
        assertFalse(entry.apply(null, KEY_B), "no host, nothing saved");
        assertEquals(1, stored.size());
        assertTrue(entry.apply("a.example", ""));
        assertNull(stored.get("a.example"));
    }
}
