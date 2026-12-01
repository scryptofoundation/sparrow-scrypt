package com.sparrowwallet.sparrow.settings;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * The access key field beside a server's host or URL. It shows the key stored for the host; a key the user typed and
 * has not applied yet stays as typed when the host changes, since the host may be typed after the key. A key is saved
 * only when the server is applied, for the host being applied, never on leaving the field: the host may still change.
 * Only a key the user edited since it was loaded is ever saved, so a key loaded for one host can never be saved for
 * another, however the server changed (the port, a recent server, an alias) without the field being refreshed.
 */
final class AccessKeyEntry {
    private final Function<String, String> stored;
    private final BiConsumer<String, String> save;
    //What the field was last given (a stored key, or one just applied); any other text is the user's unsaved typing
    private String shown = "";

    AccessKeyEntry(Function<String, String> stored, BiConsumer<String, String> save) {
        this.stored = stored;
        this.save = save;
    }

    /** The text for the key field once the host is host: the key stored for it, unless the field holds the user's unsaved typing. */
    String shownFor(String host, String fieldText) {
        String text = fieldText == null ? "" : fieldText;
        if(!text.equals(shown)) {
            return text;
        }
        shown = storedFor(host);
        return shown;
    }

    /** Saves the field's key for the host being applied, if the user edited it since it was loaded; whether the stored key changed. */
    boolean apply(String host, String fieldText) {
        String text = fieldText == null ? "" : fieldText;
        if(host == null || text.equals(shown)) {
            return false;
        }
        shown = text;
        String key = text.strip();
        if(storedFor(host).equals(key)) {
            return false;
        }
        save.accept(host, key);
        return true;
    }

    private String storedFor(String host) {
        return host == null ? "" : Objects.requireNonNullElse(stored.apply(host), "");
    }
}
