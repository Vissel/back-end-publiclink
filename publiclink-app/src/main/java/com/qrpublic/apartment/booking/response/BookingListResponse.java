package com.qrpublic.apartment.booking.response;

import lombok.Data;

import java.util.List;

/**
 * Response of the unified booking list. A seller/admin sees {@link #groups}
 * (buyers grouped by display name); an authenticated non-owner sees the flat
 * self-only {@link #records}. Guests receive neither.
 */
@Data
public class BookingListResponse {
    /** True when the caller owns the page (or is an admin acting for them). */
    private boolean sellerView;
    /** Seller/admin view: one entry per buyer display name. */
    private List<BookingGroupDTO> groups;
    /** Buyer view (and group drill-down): flat records. */
    private List<BookingRecordDTO> records;
    /**
     * Total records matching the query (records for buyer view, groups for seller).
     */
    private long total;
    private int page;
    private int size;
    private boolean hasMore;
}
