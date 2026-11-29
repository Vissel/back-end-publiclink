package com.qrpublic.apartment.news.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The pure toggle rules, no database: same value clears, opposite flips,
 * 0 always clears, and the deltas must be exactly what the tallies need.
 */
class VotePlanTest {

    @Test
    void firstUpvoteAddsOneUp() {
        VotePlan plan = VotePlan.plan(null, 1);
        assertEquals(1, plan.newVote());
        assertEquals(1, plan.deltaUp());
        assertEquals(0, plan.deltaDown());
        assertEquals(1, plan.deltaScore());
    }

    @Test
    void sameValueAgainClearsTheReaction() {
        VotePlan plan = VotePlan.plan(1, 1);
        assertEquals(0, plan.newVote());
        assertEquals(-1, plan.deltaUp());
        assertEquals(-1, plan.deltaScore(), "clearing an upvote lowers the score by one");
    }

    @Test
    void oppositeValueFlipsBothTallies() {
        VotePlan plan = VotePlan.plan(1, -1);
        assertEquals(-1, plan.newVote());
        assertEquals(-1, plan.deltaUp());
        assertEquals(1, plan.deltaDown());
        assertEquals(-2, plan.deltaScore());

        VotePlan back = VotePlan.plan(-1, 1);
        assertEquals(1, back.newVote());
        assertEquals(1, back.deltaUp());
        assertEquals(-1, back.deltaDown());
        assertEquals(2, back.deltaScore());
    }

    @Test
    void explicitZeroClearsAndStaysNeutralWithoutARow() {
        assertEquals(0, VotePlan.plan(null, 0).newVote());
        assertEquals(0, VotePlan.plan(null, 0).deltaUp());
        assertEquals(0, VotePlan.plan(-1, 0).newVote());
        assertEquals(-1, VotePlan.plan(-1, 0).deltaDown());
        assertEquals(1, VotePlan.plan(-1, 0).deltaScore());
    }
}
