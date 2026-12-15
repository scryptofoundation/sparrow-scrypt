package com.sparrowwallet.sparrow.mweb;

import com.google.protobuf.ByteString;
import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.KeyDerivation;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.crypto.ChildNumber;
import com.sparrowwallet.drongo.crypto.ECKey;
import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.drongo.psbt.PSBT;
import com.sparrowwallet.drongo.wallet.DeterministicSeed;
import com.sparrowwallet.drongo.wallet.Keystore;
import com.sparrowwallet.sparrow.EventManager;
import com.sparrowwallet.sparrow.mweb.proto.PsbtSignRequest;
import com.sparrowwallet.sparrow.mweb.proto.RpcGrpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The app's MWEB signing step against the MWEB daemon itself (the mweb library, started on regtest with no node to talk to: signing asks
 * the chain nothing). The PSBT is a 2 of 3 Litecoin regtest spend of throwaway test keys with nothing MWEB in it, carrying its three
 * account keys. The daemon answers with the master fingerprint of each reversed; the app must hand on the ones it sent.
 */
public class MwebServerAccountKeysTest {
    @Test
    public void theMwebSigningStepKeepsTheAccountKeysOfThePsbt() throws Exception {
        //Under the build folder and left there: the daemon keeps its files open for a moment after it is stopped, so they cannot be deleted here
        Path dir = Files.createDirectories(Path.of("build", "tmp", "mwebd-account-keys").toAbsolutePath());
        Network previousNetwork = Network.get();
        Coin previousCoin = Coin.beginScope(Coin.LITECOIN);
        Network.set(Network.REGTEST);
        int port = MwebLibrary.INSTANCE.start("regtest", dir.toString(), "");
        Assertions.assertTrue(port > 0, "mwebd did not start");
        ManagedChannel channel = ManagedChannelBuilder.forAddress("localhost", port).usePlaintext().build();
        try {
            RpcGrpc.RpcBlockingStub stub = RpcGrpc.newBlockingStub(channel);
            Keystore keystore = keystore();
            PSBT psbt = PSBT.fromString(SENT);
            List<String> sent = fingerprints(psbt);
            Assertions.assertEquals(List.of("28a2ea7c", "6cbc5b34", "561ae992"), sent);

            //What the daemon itself answers, for the record of the run
            PSBT raw = PSBT.fromString(stub.psbtSign(PsbtSignRequest.newBuilder().setPsbtB64(SENT)
                    .setScanSecret(ByteString.copyFrom(keystore.getMwebScanPrivateKey().getPrivKeyBytes()))
                    .setSpendSecret(ByteString.copyFrom(new ECKey().getPrivKeyBytes())).build()).getPsbtB64());
            System.out.println("mwebd answered psbtSign with fingerprints " + fingerprints(raw) + " for " + sent);

            PSBT answer = server(stub).psbtSign(psbt, keystore);

            Assertions.assertEquals(sent, fingerprints(answer), "The PSBT that comes back from the MWEB step must carry the fingerprints that went in");

            psbt.combine(answer);
            Assertions.assertEquals(sent, fingerprints(psbt), "and so must the PSBT it is combined into");
            Assertions.assertEquals(SENT, psbt.toBase64String(), "With nothing MWEB to sign, the step must leave the PSBT as it was");
        } finally {
            channel.shutdownNow();
            MwebLibrary.INSTANCE.stop(port);
            Network.set(previousNetwork);
            Coin.endScope(previousCoin);
        }
    }

    /** The app's own MwebServer talking to the daemon started here. It is taken off the event bus so no connection event starts another. */
    private static MwebServer server(RpcGrpc.RpcBlockingStub stub) throws Exception {
        Constructor<MwebServer> constructor = MwebServer.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        MwebServer server = constructor.newInstance();
        EventManager.get().unregister(server);
        Field field = MwebServer.class.getDeclaredField("stub");
        field.setAccessible(true);
        field.set(server, stub);
        return server;
    }

    private static Keystore keystore() throws Exception {
        DeterministicSeed seed = new DeterministicSeed("absent essay fox snake vast pumpkin height crouch silent bulb excuse razor", "", 0, DeterministicSeed.Type.BIP39);
        Keystore keystore = Keystore.fromSeed(seed, PolicyType.MULTI_HD, KeyDerivation.parsePath("m/48'/1'/0'/2'"));
        List<ChildNumber> scanPath = KeyDerivation.parsePath("m/48'/1'/0'/2'/0'");
        keystore.setMwebScanPrivateKey(keystore.getExtendedMasterPrivateKey().getKey(scanPath));
        return keystore;
    }

    private static List<String> fingerprints(PSBT psbt) {
        return psbt.getExtendedPublicKeys().values().stream().map(KeyDerivation::getMasterFingerprint).toList();
    }

    private static final String SENT = "cHNidP8BAH0BAAAAAUvKw/hll6qyGL0sZCuVuUCt6uSsyapazFQPTUQJH2JhAAAAAAD/////AgAtMQEAAAAAFgAU9VhpvwUf+pUqOJzkS2v1v7xqs83gPMgBAAAAACIAIDP1XV9u50q/SkGSl2J1FA9rPbZPbIcT1mFiLEXXl8hpAAAAAE8BBDWHzwQCMfSRgAAAAuvO7hO25KdjtbQz3er0jbnQXYO3XnuquURdXg+s4d2OAnb0gtopPnIm8kpuy9GHytgG2Noiq3fqxcvuRh4SLPpaFCii6nwwAACAAQAAgAAAAIACAACATwEENYfPBIc7LTGAAAACXM93IoQE9xGtumBvUtu6ktpSosm6XTsyAjS94d5piPYC1eR4dN2D0kQvA8HYcv6//wyw1SmmzRy/hhlQvuSzxq0UbLxbNDAAAIABAACAAAAAgAIAAIBPAQQ1h88Ek82Ui4AAAAKkfPHnXKMAHwK4UrvQJxEJDQVMvm7+gok5A5iBPL2VnAMENy4+BJ+md+x6cJd3GhjMMsFJvhPTQw2xOohuC3GEchRWGumSMAAAgAEAAIAAAACAAgAAgAABAF4BAAAAAbBUK3l8mXo214C/eVMW5NI6oJghj4YRv5SoURJ34wnEAQAAAAD/////AYDw+gIAAAAAIgAgNfndksJy2JsYaO9cOHa/uvSbFBkOr23Xwz76SlYwMwoAAAAAAQErgPD6AgAAAAAiACA1+d2SwnLYmxho71w4dr+69JsUGQ6vbdfDPvpKVjAzCgEFaVIhAqDdOC3WnGMC7BG0a0r0VMNyrlac+qTbz9/RTKhk68CmIQMe9H6gNUhqAUo5zcXlAE1G3a/Z9M+5Gsf9Xjx/M2eSvSED4Sm/8AEDYsLnHU3o2E3aw7bajj/dvSE5ZideKAiSKiJTriIGAqDdOC3WnGMC7BG0a0r0VMNyrlac+qTbz9/RTKhk68CmHGy8WzQwAACAAQAAgAAAAIACAACAAAAAAAAAAAAiBgMe9H6gNUhqAUo5zcXlAE1G3a/Z9M+5Gsf9Xjx/M2eSvRxWGumSMAAAgAEAAIAAAACAAgAAgAAAAAAAAAAAIgYD4Sm/8AEDYsLnHU3o2E3aw7bajj/dvSE5ZideKAiSKiIcKKLqfDAAAIABAACAAAAAgAIAAIAAAAAAAAAAAAAAAQFpUiEC0mFFA7pWjy9Mm1IVnKGFUNxR86eNVCK8+rCNXLbdL/IhAvzHxS+BBH3GJHP6ZHr59cp96t7afjuO+JUYvBARJJ5NIQOf+FLIFuODJBuCr3ratIg+OSekg+T95BQ16XnUjvOi7VOuIgIC0mFFA7pWjy9Mm1IVnKGFUNxR86eNVCK8+rCNXLbdL/IcbLxbNDAAAIABAACAAAAAgAIAAIABAAAAAAAAACICAvzHxS+BBH3GJHP6ZHr59cp96t7afjuO+JUYvBARJJ5NHFYa6ZIwAACAAQAAgAAAAIACAACAAQAAAAAAAAAiAgOf+FLIFuODJBuCr3ratIg+OSekg+T95BQ16XnUjvOi7Rwooup8MAAAgAEAAIAAAACAAgAAgAEAAAAAAAAAAA==";
}
