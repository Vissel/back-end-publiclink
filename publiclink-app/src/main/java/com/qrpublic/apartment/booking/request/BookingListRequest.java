package com.qrpublic.apartment.booking.request;

import lombok.Data;

/**
 * One unified booking-list page. The environment is identified by the public
 * link token so the seller/buyer authorization is resolved exactly like every
 * other page call; the caller's identity comes from the gateway header, never
 * from this body.
 */
@Data
public class BookingListRequest {
    /** Public link token of the sale page. */
    private String token;
    /** 1-based page number. */
    private Integer page = 1;
    /** Page size, clamped server-side. */
    private Integer size = 30;
    /**
     * Free-text filter applied server-side (buyer name, username, class/court
     * title, coach, status). The frontend filters its cached page locally
     * first and only sends this when it needs matches beyond the cache.
     */
    private String q;
}
