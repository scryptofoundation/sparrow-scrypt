package com.sparrowwallet.sparrow.wallet;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.wallet.Wallet;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * A payment row of the Send tab is given no wallet form of its own. Its check that warns of a recipient address which is also a valid
 * address of another coin (Dogecoin and Dingocoin share theirs) asked the row for its wallet, found none, and so never warned.
 */
public class PaymentRowWalletTest {
    @Test
    public void aPaymentRowsWalletIsThatOfTheSendTabItSitsIn() {
        PaymentController payment = new PaymentController();
        Assertions.assertNull(payment.getWalletForm(), "a row not yet placed in a Send tab has no wallet");

        Wallet wallet = new Wallet("dogecoin wallet");
        wallet.setCoin(Coin.DOGECOIN);
        WalletForm form = new WalletForm(null, wallet);
        SendController send = new SendController();
        send.walletForm = form;
        payment.setSendController(send);

        Assertions.assertSame(form, payment.getWalletForm());
        Assertions.assertEquals(Coin.DOGECOIN, payment.getWalletForm().getWallet().getCoin());
    }
}
