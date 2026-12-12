package com.sparrowwallet.sparrow;

import com.sparrowwallet.drongo.Coin;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Scopes the thread of each test of a class to a coin, for tests that reach a server connection or a chain tip without naming one. Such a
 * lookup takes the coin of the thread's scope and fails where there is none, except on the JavaFX application thread, which a test thread is
 * not. The coin is the focused one, which is the coin these tests resolved before a lookup needed a scope. It covers setup and teardown as well
 * as the test, and a scope the test opens itself nests inside it.
 */
public class TestCoinScope implements BeforeEachCallback, AfterEachCallback {
    private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(TestCoinScope.class);
    private static final String PREVIOUS = "previous";

    @Override
    public void beforeEach(ExtensionContext context) {
        //Held in an array, since the scope a test thread starts from is usually none at all
        context.getStore(NAMESPACE).put(PREVIOUS, new Coin[] {Coin.beginScope(Coin.getGlobal())});
    }

    @Override
    public void afterEach(ExtensionContext context) {
        Coin[] previous = context.getStore(NAMESPACE).remove(PREVIOUS, Coin[].class);
        if(previous != null) {
            Coin.endScope(previous[0]);
        }
    }
}
