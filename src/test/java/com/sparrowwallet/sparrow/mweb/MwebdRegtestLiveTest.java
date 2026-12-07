package com.sparrowwallet.sparrow.mweb;

import com.google.protobuf.ByteString;
import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.Network;
import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.address.Address;
import com.sparrowwallet.drongo.crypto.ECKey;
import com.sparrowwallet.drongo.protocol.Script;
import com.sparrowwallet.drongo.protocol.Sha256Hash;
import com.sparrowwallet.drongo.protocol.Transaction;
import com.sparrowwallet.drongo.wallet.MwebUtils;
import com.sparrowwallet.sparrow.mweb.proto.*;
import io.grpc.Context;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * The app's MWEB client (mwebd, loaded as the mweb library exactly as MwebServer loads it) against a Litecoin Core
 * regtest node on 127.0.0.1:19444 (testnet-infra win\\ltc-regtest-v24.ps1 for the 24.0.1 release candidate).
 *
 * Opt-in: MWEBD_REGTEST_DIR is a scratch folder (throwaway keys and mwebd's data live there), MWEBD_REGTEST_TIP the
 * node's height, MWEBD_REGTEST_PEGOUT a regtest address of the node's wallet. The first run syncs and prints an MWEB
 * address: pay it from the node (fund, mine 1) and raise the tip. The next run must find that coin by scanning, spend
 * half of it to the peg-out address through mwebd and have the node accept the transaction. A run after the next block
 * lists the change (address index 0) and no longer the spent coin. Litecoin Core 24 writes regtest MWEB addresses with
 * "rmweb" where 0.21 and mwebd use "tmweb": re-encode the address before paying it from a 24 node.
 */
public class MwebdRegtestLiveTest {
    @Test
    public void syncReceiveAndPegOut() throws Exception {
        String base = System.getenv("MWEBD_REGTEST_DIR");
        Assumptions.assumeTrue(base != null && !base.isEmpty(), "set MWEBD_REGTEST_DIR to run the mwebd regtest test");
        int tip = Integer.parseInt(System.getenv("MWEBD_REGTEST_TIP"));
        Path dir = Path.of(base);
        Files.createDirectories(dir.resolve("mweb"));
        byte[] scanSecret = secret(dir.resolve("scan-secret.txt"));
        byte[] spendSecret = secret(dir.resolve("spend-secret.txt"));
        byte[] spendPubKey = ECKey.fromPrivate(spendSecret).getPubKey();

        Network previousNetwork = Network.get();
        Coin previousCoin = Coin.beginScope(Coin.LITECOIN);
        Network.set(Network.REGTEST);
        int port = MwebLibrary.INSTANCE.start("regtest", dir.resolve("mweb").toString(), "");
        Assertions.assertTrue(port > 0, "mwebd did not start");
        ManagedChannel channel = ManagedChannelBuilder.forAddress("localhost", port).usePlaintext().build();
        try {
            RpcGrpc.RpcBlockingStub stub = RpcGrpc.newBlockingStub(channel);

            //1. Headers, MWEB headers and the MWEB output set, all from the node over p2p
            StatusResponse status = null;
            for(int i = 0; i < 90; i++) {
                status = stub.status(StatusRequest.newBuilder().build());
                if(status.getBlockHeaderHeight() >= tip && status.getMwebHeaderHeight() >= tip && status.getMwebUtxosHeight() >= tip) {
                    break;
                }
                Thread.sleep(1000);
            }
            log("status: block headers " + status.getBlockHeaderHeight() + ", mweb headers " + status.getMwebHeaderHeight()
                    + ", mweb utxos " + status.getMwebUtxosHeight() + " (node tip " + tip + ")");
            Assertions.assertTrue(status.getBlockHeaderHeight() >= tip, "block headers did not reach the node's tip");
            Assertions.assertTrue(status.getMwebHeaderHeight() >= tip, "MWEB headers did not reach the node's tip");
            Assertions.assertTrue(status.getMwebUtxosHeight() >= tip, "MWEB outputs did not reach the node's tip");

            //2. Addresses: index 0 is change, 1 the first receive address
            List<String> addresses = stub.addresses(AddressRequest.newBuilder().setFromIndex(0).setToIndex(3)
                    .setScanSecret(ByteString.copyFrom(scanSecret)).setSpendPubkey(ByteString.copyFrom(spendPubKey)).build()).getAddressList();
            log("receive address (index 1): " + addresses.get(1));
            Assertions.assertNotNull(Address.fromString(addresses.get(1)), "the app must read the address mwebd derived");

            //3. Scan for our coins
            List<Utxo> utxos = scan(stub, scanSecret);
            for(Utxo utxo : utxos) {
                log("utxo " + utxo.getOutputId() + " value " + utxo.getValue() + " height " + utxo.getHeight() + " address index " + addresses.indexOf(utxo.getAddress()));
            }
            List<String> spentIds = stub.spent(SpentRequest.newBuilder().addAllOutputId(utxos.stream().map(Utxo::getOutputId).toList()).build()).getOutputIdList();
            log("spent: " + spentIds);
            Utxo coin = utxos.stream().filter(utxo -> utxo.getHeight() > 0 && !spentIds.contains(utxo.getOutputId()) && addresses.contains(utxo.getAddress())).findFirst().orElse(null);
            Assumptions.assumeTrue(coin != null, "not funded yet: pay " + addresses.get(1) + " from the node and mine a block");

            //4. Spend it: half to a transparent address of the node (a peg-out), the rest back as MWEB change
            String pegOut = System.getenv("MWEBD_REGTEST_PEGOUT");
            Assumptions.assumeTrue(pegOut != null && !pegOut.isEmpty(), "set MWEBD_REGTEST_PEGOUT to spend");
            Transaction tx = new Transaction();
            tx.addInput(Sha256Hash.wrap(coin.getOutputId()), addresses.indexOf(coin.getAddress()), new Script(List.of()));
            tx.addOutput(coin.getValue() / 2, Address.fromString(pegOut));
            //The wallet names its own change output, as the send screen does: mwebd adds none, and what is left over is the fee
            tx.addOutput(MwebUtils.adjustScript(new Transaction().addOutput(coin.getValue() / 2 - 100_000, Address.fromString(addresses.get(0)))));
            CreateResponse created = stub.create(CreateRequest.newBuilder().setRawTx(ByteString.copyFrom(tx.bitcoinSerialize()))
                    .setScanSecret(ByteString.copyFrom(scanSecret)).setSpendSecret(ByteString.copyFrom(spendSecret))
                    .setFeeRatePerKb(100_000).setDryRun(false).build());
            log("created " + created.getRawTx().size() + " bytes, new outputs " + created.getOutputIdList());
            String txid = stub.broadcast(BroadcastRequest.newBuilder().setRawTx(created.getRawTx()).build()).getTxid();
            log("broadcast txid " + txid);
            Assertions.assertFalse(txid.isEmpty());
            Assertions.assertEquals(1, created.getOutputIdCount(), "one new MWEB output: the change");
        } finally {
            channel.shutdownNow();
            MwebLibrary.INSTANCE.stop(port);
            Network.set(previousNetwork);
            Coin.endScope(previousCoin);
        }
    }

    /** What the stream sends in its first seconds: the coins already on the chain. */
    private static List<Utxo> scan(RpcGrpc.RpcBlockingStub stub, byte[] scanSecret) throws InterruptedException {
        List<Utxo> utxos = Collections.synchronizedList(new ArrayList<>());
        Context.CancellableContext context = Context.current().withCancellation();
        Thread reader = new Thread(() -> context.run(() -> {
            try {
                Iterator<Utxo> iterator = stub.utxos(UtxosRequest.newBuilder().setFromHeight(0).setScanSecret(ByteString.copyFrom(scanSecret)).build());
                while(iterator.hasNext()) {
                    utxos.add(iterator.next());
                }
            } catch(RuntimeException e) {
                //cancelled
            }
        }), "mwebd utxo reader");
        reader.setDaemon(true);
        reader.start();
        Thread.sleep(8000);
        context.cancel(null);
        return new ArrayList<>(utxos);
    }

    private static byte[] secret(Path file) throws Exception {
        if(!Files.exists(file)) {
            byte[] fresh = new byte[32];
            new SecureRandom().nextBytes(fresh);
            Files.writeString(file, Utils.bytesToHex(fresh), StandardCharsets.UTF_8);
        }
        return Utils.hexToBytes(Files.readString(file, StandardCharsets.UTF_8).trim());
    }

    private static void log(String message) {
        System.out.println("[mwebd regtest] " + message);
    }
}
