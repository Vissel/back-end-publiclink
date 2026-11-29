package com.qrpublic.apartment.news.request;

import lombok.Data;

/**
 * One vote click: 1 up, -1 down, 0 clear. Re-sending the current value
 * toggles the reaction off (the domain decides, see VotePlan); the viewer's
 * identity is never part of this body, only the gateway-forwarded X-User-ID.
 */
@Data
public class VoteRequest {
    private Integer vote;
}
