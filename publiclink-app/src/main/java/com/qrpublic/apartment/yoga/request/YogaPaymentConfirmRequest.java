package com.qrpublic.apartment.yoga.request;

import lombok.Data;

/**
 * Buyer self-report of a transfer payment.
 *
 * <p>
 * The booking code addresses the row; the product token binds it to the
 * environment so a code from another page is refused. {@code confirmToken} is
 * only sent by an anonymous visitor - it is the capability issued when the
 * booking was created. An authenticated caller omits it and is checked
 * against the booking owner instead.
 */
@Data
public class YogaPaymentConfirmRequest {
    private String token;
    private String bookingCode;
    private String confirmToken;
}
