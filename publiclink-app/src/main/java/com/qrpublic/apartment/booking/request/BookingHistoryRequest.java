package com.qrpublic.apartment.booking.request;

import lombok.Data;

/**
 * The signed-in caller's own purchases across every product, for the home
 * page history. Identity always comes from the gateway header.
 */
@Data
public class BookingHistoryRequest {
    private Integer page = 1;
    private Integer size = 30;
    private String q;
}
