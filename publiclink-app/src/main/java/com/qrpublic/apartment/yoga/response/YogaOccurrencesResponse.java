package com.qrpublic.apartment.yoga.response;

import com.qrpublic.apartment.core.model.YogaOccurrenceModel;
import lombok.Data;

import java.util.List;

/**
 * Shared list envelope for calendar occurrences and the below-calendar class
 * list (same shape, different range).
 */
@Data
public class YogaOccurrencesResponse {
    private List<YogaOccurrenceModel> items;
    /** true when the caller is the owning seller (edit affordances) */
    private boolean sellerView;
    /** plan summary for the logged-in buyer banner; null when none */
    private com.qrpublic.apartment.core.model.SellerPlanModel buyerPlan;
    /**
     * Name to prefill the booking form with: the caller's full name, falling
     * back to the account name. Null for anonymous visitors.
     */
    private String buyerFullName;
    private String productName;
    private java.math.BigDecimal dropInPrice;
    /**
     * ISO-8601 instant with offset at which the response was produced, in
     * the yoga schedule zone. The frontend calibrates its own clock against
     * this so class start boundaries age correctly regardless of the visitor's
     * device timezone or clock drift.
     */
    private String serverNow;
    /** IANA zone id the server used for schedule semantics. */
    private String timeZone;

    public static YogaOccurrencesResponse of(List<YogaOccurrenceModel> items, boolean sellerView) {
        YogaOccurrencesResponse response = new YogaOccurrencesResponse();
        response.setItems(items);
        response.setSellerView(sellerView);
        return response;
    }
}
