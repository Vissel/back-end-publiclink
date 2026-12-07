package com.qrpublic.apartment.yoga.response;

import lombok.Data;

import java.util.List;

/**
 * Result of the buyer-plan account search. The four groups are tried in a fixed
 * priority and the search stops at the first one that has any match, so
 * {@code accounts} always belongs to a single {@code matchGroup} and is never a
 * merge across groups. {@code total} is that winning group's full match count
 * (for pagination), not just the page returned.
 */
@Data
public class SellerPlanAccountSearchResponse {

    public static final String GROUP_BUYER_NAME = "BUYER_NAME";
    public static final String GROUP_BUYER_USERNAME = "BUYER_USERNAME";
    public static final String GROUP_SELLER_NAME = "SELLER_NAME";
    public static final String GROUP_SELLER_USERNAME = "SELLER_USERNAME";
    /**
     * No group matched; the frontend may then offer explicit new-account creation.
     */
    public static final String GROUP_NONE = "NONE";

    private List<SellerPlanAccountView> accounts;
    private int total;
    private String matchGroup;
    private int page;
    private int size;
}
