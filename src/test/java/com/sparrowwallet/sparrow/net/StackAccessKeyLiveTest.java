package com.sparrowwallet.sparrow.net;

import com.google.common.net.HostAndPort;
import com.sparrowwallet.sparrow.SparrowWallet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The real transport against a live Scrypto stack. Runs only with STACK_HOST set to its Electrum host and port, and
 * STACK_KEY_FILE set to a file holding a key issued for the check; the key is never printed.
 */
@EnabledIfEnvironmentVariable(named = "STACK_HOST", matches = ".+")
@EnabledIfEnvironmentVariable(named = "STACK_KEY_FILE", matches = ".+")
public class StackAccessKeyLiveTest {
    @TempDir(cleanup = CleanupMode.NEVER)
    private static Path tempHome;

    private static final HostAndPort STACK = System.getenv("STACK_HOST") == null ? null : HostAndPort.fromString(System.getenv("STACK_HOST")).withDefaultPort(50002);

    @BeforeAll
    public static void setUp() {
        System.setProperty(SparrowWallet.APP_HOME_PROPERTY, tempHome.toString());
    }

    @AfterAll
    public static void tearDown() {
        System.clearProperty(SparrowWallet.APP_HOME_PROPERTY);
    }

    private static void startReading(TcpTransport transport) {
        Thread reader = new Thread(() -> {
            try {
                transport.readInputLoop();
            } catch(ServerException e) {
                //Closed
            }
        });
        reader.setDaemon(true);
        reader.start();
    }

    @Test
    public void unlocksAndReadsTheTip() throws Exception {
        TcpOverTlsTransport transport = new TcpOverTlsTransport(STACK);
        transport.setAccessKey(Files.readString(Path.of(System.getenv("STACK_KEY_FILE"))).strip());
        transport.connect();
        startReading(transport);
        try {
            assertTrue(transport.pass("{\"id\":1,\"method\":\"server.version\",\"params\":[\"live-check\",\"1.4\"]}").contains("Fulcrum"));
            String tip = transport.pass("{\"id\":2,\"method\":\"blockchain.headers.subscribe\",\"params\":[]}");
            assertTrue(tip.matches("(?s).*\"height\"\\s*:\\s*3\\d{6}.*"), "a Litecoin mainnet tip");
        } finally {
            transport.close();
        }
    }

    @Test
    public void theAppsOwnKeyedTransportVerifiesTheStacksCertificateAndUnlocks() throws Exception {
        String key = Files.readString(Path.of(System.getenv("STACK_KEY_FILE"))).strip();
        com.sparrowwallet.sparrow.io.Config.get().setAccessKey(STACK.getHost(), key);
        try {
            CloseableTransport built = ElectrumServer.newTransport(ServerType.ELECTRUM_SERVER,
                    new com.sparrowwallet.sparrow.io.Server("ssl://" + STACK), null, null);
            TcpTransport transport = assertInstanceOf(TcpTransport.class, built);
            transport.connect();
            startReading(transport);
            try {
                assertTrue(transport.pass("{\"id\":1,\"method\":\"server.version\",\"params\":[\"live-check\",\"1.4\"]}").contains("Fulcrum"));
            } finally {
                transport.close();
            }
        } finally {
            com.sparrowwallet.sparrow.io.Config.get().setAccessKey(STACK.getHost(), null);
        }
    }

    @Test
    public void withoutTheKeyTheUserIsToldOneIsNeeded() throws Exception {
        TcpOverTlsTransport transport = new TcpOverTlsTransport(STACK);
        transport.connect();
        startReading(transport);
        try {
            AccessKeyException e = assertThrows(AccessKeyException.class,
                    () -> transport.pass("{\"id\":1,\"method\":\"server.version\",\"params\":[\"live-check\",\"1.4\"]}"));
            assertEquals("This server needs an access key.", e.getMessage());
        } finally {
            transport.close();
        }
    }
}
