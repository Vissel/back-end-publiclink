package com.qrpublic.apartment.booking.response;

import lombok.Data;

/**
 * One booking/order row in the unified read model, regardless of which table
 * it came from. The frontend renders the same table for yoga, badminton and
 * standard orders, so the shape is deliberately uniform and the native
 * status/mode are carried alongside a normalized payment verdict.
 */
@Data
public class BookingRecordDTO {
    /** ORDER | YOGA | BADMINTON */
    private String kind;
    /** Stable identifier inside its table, prefixed by kind for cross-type use. */
    private String recordId;
    /** bookingCode for bookings, order id for orders. */
    private String reference;

    private String envId;
    /**
     * In-app address of the environment: the short link path (/s/<slug>) once
     * the row has a slug, otherwise the legacy bare token. The frontend maps
     * both shapes onto the page route.
     */
    private String publicLink;
    private String productName;

    private String buyerName;
    private String buyerUsername;
    /** True when no account is attached (anonymous walk-in or legacy row). */
    private boolean guest;

    /** Creation time of the booking/order, ISO-8601 local string. */
    private String bookedAt;
    /** Service date (yyyy-MM-dd) for bookings; null for orders. */
    private String serviceDate;
    private String startTime;
    private String endTime;

    /** Class title, court name or product name. */
    private String itemTitle;
    private String coach;
    private Integer quantity;
    /** Unit label for orders ("pcs", "kg"), null for bookings. */
    private String unit;

    /** Native status: BOOKED/CANCELLED, PENDING_PAYMENT/..., ORDERED. */
    private String status;
    /** True when the business considers the row paid. */
    private boolean paid;
    /** Booking-specific flags. */
    private boolean attended;
    private boolean delivered;
    /** PLAN or PAY_AS_YOU_GO for yoga, null otherwise. */
    private String paymentMode;
}
