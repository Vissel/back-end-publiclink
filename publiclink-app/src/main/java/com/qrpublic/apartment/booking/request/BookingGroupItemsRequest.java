package com.qrpublic.apartment.booking.request;

import lombok.Data;

/**
 * Continuation of one seller-side buyer group, so a buyer with many bookings
 * is never truncated by the group list's own page size.
 */
@Data
public class BookingGroupItemsRequest {
    private String token;
    /** Normalized group key (trimmed, lowercased display name). */
    private String groupKey;
    private Integer page = 1;
    private Integer size = 30;
    private String q;
}
