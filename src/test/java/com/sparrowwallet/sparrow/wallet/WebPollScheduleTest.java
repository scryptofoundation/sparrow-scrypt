package com.sparrowwallet.sparrow.wallet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A wallet on a web server reads its whole history again on a new block, one request per address. With its coin in front it does so on every
 * block, as before. With its coin in the background it does so no more often than every few minutes, and catches up at once when its coin
 * comes to the front.
 */
public class WebPollScheduleTest {
    private static final long MINUTE = 60 * 1000;
    private static final long START = 1_700_000_000_000L;

    @Test
    public void aWalletOfTheCoinInFrontPollsOnEveryBlock() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);

        for(int block = 1; block <= 10; block++) {
            assertTrue(schedule.newBlock(true, START + block * MINUTE), "block " + block);
        }
    }

    @Test
    public void aWalletInTheBackgroundPollsNoMoreOftenThanTheInterval() {
        WebPollSchedule schedule = new WebPollSchedule();
        //Its coin connected, and its history was read
        schedule.polled(START);

        int polls = 0;
        for(int block = 1; block <= 20; block++) {
            if(schedule.newBlock(false, START + block * MINUTE)) {
                polls++;
                assertEquals(0, block % 5, "polled on block " + block);
            }
        }

        //A block a minute for twenty minutes, and an interval of five
        assertEquals(5 * MINUTE, WebPollSchedule.BACKGROUND_INTERVAL_MILLIS);
        assertEquals(4, polls);
    }

    @Test
    public void aWalletInTheBackgroundNeverPollsWithoutANewBlock() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);

        //Blocks an hour apart: one poll for each, and none in between, since a poll is only ever made for a block
        assertTrue(schedule.newBlock(false, START + 60 * MINUTE));
        assertTrue(schedule.newBlock(false, START + 120 * MINUTE));
    }

    @Test
    public void aWalletThatSkippedABlockCatchesUpWhenItsCoinComesToTheFront() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);
        assertFalse(schedule.newBlock(false, START + MINUTE));

        assertTrue(schedule.cameToFront(START + 2 * MINUTE));
        //Once: it is up to date until the next block
        assertFalse(schedule.cameToFront(START + 2 * MINUTE + 1));
        //And the interval runs from the catch up
        assertFalse(schedule.newBlock(false, START + 6 * MINUTE));
        assertTrue(schedule.newBlock(false, START + 7 * MINUTE));
    }

    @Test
    public void aWalletThatSkippedNothingDoesNotPollOnComingToTheFront() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);
        assertFalse(schedule.cameToFront(START + MINUTE));

        //It polled for the last block in the background, so there is nothing newer to read
        assertTrue(schedule.newBlock(false, START + 5 * MINUTE));
        assertFalse(schedule.cameToFront(START + 6 * MINUTE));
    }

    @Test
    public void aReadForAnotherReasonCountsAsThePoll() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);
        assertFalse(schedule.newBlock(false, START + MINUTE));

        //Its coin connected again, which reads the whole history
        schedule.polled(START + 2 * MINUTE);
        assertFalse(schedule.cameToFront(START + 3 * MINUTE));
        assertFalse(schedule.newBlock(false, START + 6 * MINUTE));
    }

    @Test
    public void aWalletThatHasNeverPolledPollsOnItsFirstBlock() {
        assertTrue(new WebPollSchedule().newBlock(false, START));
    }

    @Test
    public void aBlockThatComesDuringAReadStartsNoOtherRead() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);
        //A server that allows fifteen requests a minute takes several minutes over a wallet, and a block comes every minute
        schedule.readStarted(START);

        for(int block = 1; block <= 4; block++) {
            assertFalse(schedule.newBlock(true, START + block * MINUTE), "block " + block);
        }

        //The read ends, and the next block is polled for
        schedule.readFinished();
        assertTrue(schedule.newBlock(true, START + 5 * MINUTE));
    }

    @Test
    public void aBlockSkippedDuringAReadIsCaughtUpWithWhenTheCoinComesToTheFront() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);
        schedule.readStarted(START);
        assertFalse(schedule.newBlock(false, START + MINUTE));

        //Not while the read is still being made
        assertFalse(schedule.cameToFront(START + 2 * MINUTE));
        schedule.readFinished();
        assertTrue(schedule.cameToFront(START + 3 * MINUTE));
    }

    @Test
    public void aServerThatLimitsRequestsIsPolledNoMoreOftenThanOnceAMinute() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);
        //In the background, and five minutes on a block is polled for
        assertTrue(schedule.newBlock(false, START + 5 * MINUTE, true));

        //The tab is clicked twenty seconds later with nothing skipped, and the next block comes six seconds after that: two polls
        //inside a minute are more than the server allows, so the block waits
        assertFalse(schedule.cameToFront(START + 5 * MINUTE + 20_000, true));
        assertFalse(schedule.newBlock(true, START + 5 * MINUTE + 26_000, true));

        //It is taken up by the next block, a minute after the last poll
        assertTrue(schedule.newBlock(true, START + 6 * MINUTE, true));
    }

    @Test
    public void comingToTheFrontTooSoonAfterAPollLeavesTheSkippedBlockToTheNextOne() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);
        //A block skipped in the background
        assertFalse(schedule.newBlock(false, START + 30_000, true));

        //The tab is clicked within the minute: no poll yet, and the block is not forgotten
        assertFalse(schedule.cameToFront(START + 40_000, true));
        assertTrue(schedule.cameToFront(START + MINUTE, true));
    }

    @Test
    public void aServerThatHasShownNoLimitIsPolledForEveryBlockHoweverClose() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);

        assertTrue(schedule.newBlock(true, START + 5_000, false));
        assertTrue(schedule.newBlock(true, START + 10_000, false));
        //The two argument forms are for such a server
        assertTrue(schedule.newBlock(true, START + 15_000));
    }

    @Test
    public void aReadThatNeverReportsItsEndDoesNotStopEveryLaterPoll() {
        WebPollSchedule schedule = new WebPollSchedule();
        schedule.polled(START);
        schedule.readStarted(START);

        assertFalse(schedule.newBlock(true, START + WebPollSchedule.READ_TIMEOUT_MILLIS - 1));
        assertTrue(schedule.newBlock(true, START + WebPollSchedule.READ_TIMEOUT_MILLIS));
    }
}
