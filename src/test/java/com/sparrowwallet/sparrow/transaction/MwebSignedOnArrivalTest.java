package com.sparrowwallet.sparrow.transaction;

import com.sparrowwallet.drongo.Utils;
import com.sparrowwallet.drongo.psbt.PSBT;
import com.sparrowwallet.drongo.psbt.PSBTParseException;
import com.sparrowwallet.sparrow.TestCoinScope;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * A transaction tab remembers whether its PSBT came in with MWEB parts already signed, since what is shown for those parts is only what the PSBT
 * says. The PSBTs here are written out by hand, field by field: nothing checks a signature, so the fields only have to be well formed.
 */
@ExtendWith(TestCoinScope.class)
public class MwebSignedOnArrivalTest {
    private static final String PUBKEY_1 = "0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798";
    private static final String PUBKEY_2 = "02c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5";
    private static final String PUBKEY_3 = "02f9308a019258c31049344f85f89d5229b531c845836f99b08601f113bce036f9";

    //Global map of a version 2 PSBT with one input, one output and one kernel
    private static final String GLOBALS = "70736274ff" + entry("02", "02000000") + entry("04", "01") + entry("05", "01") + entry("92", "01") + entry("fb", "02000000") + "00";
    private static final String MWEB_INPUT = entry("90", "22".repeat(32)) + entry("92", PUBKEY_3) + entry("97", "a086010000000000") + "00";
    private static final String TRANSPARENT_INPUT = entry("01", "8813000000000000" + "160014" + "33".repeat(20)) + entry("0e", "44".repeat(32)) + entry("0f", "00000000") + "00";
    private static final String UNSIGNED_OUTPUT = entry("03", "1027000000000000") + entry("90", PUBKEY_1 + PUBKEY_2) + "00";
    private static final String SIGNED_OUTPUT = entry("03", "1027000000000000") + entry("91", "08" + "11".repeat(32)) + entry("92", "01") + entry("93", PUBKEY_1) + entry("94", PUBKEY_2)
            + entry("95", PUBKEY_3 + "07" + "66".repeat(8) + "77".repeat(16)) + entry("96", "88".repeat(40)) + entry("97", "01".repeat(64)) + "00";
    private static final String UNSIGNED_KERNEL = entry("02", "e803000000000000") + "00";
    private static final String SIGNED_KERNEL = entry("00", "08" + "11".repeat(32)) + entry("02", "e803000000000000") + entry("06", "01") + entry("08", "01".repeat(64)) + "00";

    @Test
    public void aPsbtYetToBeSignedIsNotMarked() throws PSBTParseException {
        TransactionData txdata = new TransactionData("tx", psbt(MWEB_INPUT, UNSIGNED_OUTPUT, UNSIGNED_KERNEL));

        Assertions.assertFalse(txdata.isMwebSignedOnArrival());
    }

    @Test
    public void aPsbtOpenedWithASignedOutputIsMarked() throws PSBTParseException {
        TransactionData txdata = new TransactionData("tx", psbt(MWEB_INPUT, SIGNED_OUTPUT, UNSIGNED_KERNEL));

        Assertions.assertTrue(txdata.isMwebSignedOnArrival());
    }

    @Test
    public void aPegInOpenedWithItsMwebSideSignedIsMarked() throws PSBTParseException {
        TransactionData txdata = new TransactionData("tx", psbt(TRANSPARENT_INPUT, SIGNED_OUTPUT, SIGNED_KERNEL));

        Assertions.assertTrue(txdata.isMwebSignedOnArrival());
    }

    @Test
    public void theWalletsOwnSigningDoesNotMarkIt() throws PSBTParseException {
        //Signing replaces the PSBT with the signed one, which a later keystore of the same wallet must still be able to sign
        TransactionData txdata = new TransactionData("tx", psbt(MWEB_INPUT, UNSIGNED_OUTPUT, UNSIGNED_KERNEL));
        txdata.setPsbt(psbt(MWEB_INPUT, SIGNED_OUTPUT, SIGNED_KERNEL));

        Assertions.assertFalse(txdata.isMwebSignedOnArrival());
    }

    @Test
    public void aSignedPsbtMergedInMarksIt() throws PSBTParseException {
        TransactionData txdata = new TransactionData("tx", psbt(MWEB_INPUT, UNSIGNED_OUTPUT, UNSIGNED_KERNEL));
        txdata.psbtArrived(psbt(MWEB_INPUT, SIGNED_OUTPUT, UNSIGNED_KERNEL));

        Assertions.assertTrue(txdata.isMwebSignedOnArrival());
    }

    @Test
    public void onceMarkedItStaysMarked() throws PSBTParseException {
        TransactionData txdata = new TransactionData("tx", psbt(MWEB_INPUT, SIGNED_OUTPUT, UNSIGNED_KERNEL));
        txdata.psbtArrived(psbt(MWEB_INPUT, UNSIGNED_OUTPUT, UNSIGNED_KERNEL));
        txdata.setPsbt(psbt(MWEB_INPUT, UNSIGNED_OUTPUT, UNSIGNED_KERNEL));

        Assertions.assertTrue(txdata.isMwebSignedOnArrival());
    }

    private static PSBT psbt(String input, String output, String kernel) throws PSBTParseException {
        return new PSBT(Utils.hexToBytes(GLOBALS + input + output + kernel), false);
    }

    //Every key is one byte and every value shorter than 253 bytes, so each length is a single byte
    private static String entry(String type, String valueHex) {
        return "01" + type + String.format("%02x", valueHex.length() / 2) + valueHex;
    }
}
