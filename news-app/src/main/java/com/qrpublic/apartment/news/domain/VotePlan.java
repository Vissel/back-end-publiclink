package com.qrpublic.apartment.news.domain;

/**
 * The pure decision of one vote click, free of database and clock: given the
 * viewer's current vote (null = none) and what was requested, it names the
 * vote value that should remain (0 = none) and the exact tally deltas.
 *
 * Toggle semantics (Reddit's): the same value again clears the reaction, an
 * opposite value flips it, 0 always clears. Kept as a static pure function so
 * the rules are unit-testable without any persistence.
 */
public record VotePlan(int newVote, int deltaUp, int deltaDown, int deltaScore) {

    public static VotePlan plan(Integer current, int requested) {
        int old = current == null ? 0 : current;
        int target = requested == old ? 0 : requested;
        int deltaUp = rank(target, 1) - rank(old, 1);
        int deltaDown = rank(target, -1) - rank(old, -1);
        return new VotePlan(target, deltaUp, deltaDown, deltaUp - deltaDown);
    }

    private static int rank(int vote, int wanted) {
        return vote == wanted ? 1 : 0;
    }
}
