package com.sparrowwallet.sparrow.transaction;

import com.sparrowwallet.drongo.Coin;
import com.sparrowwallet.drongo.protocol.Transaction;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * A transaction tab is opened for one coin, and its views handle the app's events as that coin: a tab left behind another coin's is sent
 * block, connection and rate events while that other coin is in front.
 */
public class TransactionViewCoinTest {
    private static TransactionData dataOf(Coin coin) {
        TransactionData transactionData = new TransactionData("tx", new Transaction());
        transactionData.setCoin(coin);
        return transactionData;
    }

    @Test
    public void aTransactionsDataKeepsTheCoinItsTabWasOpenedFor() {
        Assertions.assertNull(new TransactionData("tx", new Transaction()).getCoin());
        Assertions.assertEquals(Coin.LITECOIN, dataOf(Coin.LITECOIN).getCoin());
    }

    @Test
    public void theTabsControllerIsOfTheTransactionsCoin() {
        TransactionController controller = new TransactionController();
        Assertions.assertNull(controller.getEventCoin(), "a controller not yet given its transaction is of no coin");

        controller.setTransactionData(dataOf(Coin.PEPECOIN));
        Assertions.assertEquals(Coin.PEPECOIN, controller.getEventCoin());
    }

    @Test
    public void aViewInsideTheTabIsOfTheTransactionsCoin() {
        TransactionData transactionData = dataOf(Coin.DOGECOIN);
        TransactionFormController view = new TransactionFormController() {
            private final TransactionForm form = new HeadersForm(transactionData);

            @Override
            protected TransactionForm getTransactionForm() {
                return form;
            }
        };

        Assertions.assertEquals(Coin.DOGECOIN, view.getEventCoin());
    }

    @Test
    public void aViewNotYetGivenItsFormIsOfNoCoin() {
        TransactionFormController view = new TransactionFormController() {
            @Override
            protected TransactionForm getTransactionForm() {
                return null;
            }
        };

        Assertions.assertNull(view.getEventCoin());
    }
}
