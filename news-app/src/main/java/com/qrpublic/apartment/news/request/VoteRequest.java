package com.qrpublic.apartment.news.request;

import lombok.Data;

/**
 * One vote click: 1 up, -1 down, 0 clear. Re-sending the current value
 * toggles the reaction off (the domain decides, see VotePlan). The viewer is
 * never part of this body: it comes from the request headers the controller
 * resolves — the gateway-forwarded X-User-ID, or the browser's X-Device-Id when
 * the visitor has no account.
 */
@Data
public class VoteRequest {
    private Integer vote;
}
