package com.qrpublic.apartment.news.response;

import lombok.Data;

/**
 * The tallies as they stand after one vote click, plus the viewer's own
 * reaction — the card re-renders straight from this, no reload needed.
 */
@Data
public class VoteResultDTO {
    private int upCount;
    private int downCount;
    private int score;
    /** null once the reaction is cleared. */
    private Integer myVote;
}
