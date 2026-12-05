package com.qrpublic.apartment.yoga.request;

import lombok.Data;

/**
 * Seller (or admin) correcting the payment state of one booking without
 * touching attendance: the second step of the seller booking dialog.
 */
@Data
public class YogaBookingPaymentRequest {
    private String token;
    private String bookingCode;
    private Boolean paid;
}
