package com.qrpublic.apartment.booking.response;

import lombok.Data;

import java.util.List;

/**
 * A seller-side buyer group: every record of one display name (a group by the
 * entered full name, per the product requirement). Records of the same name
 * intentionally share a group; the per-record username/guest badge keeps them
 * distinguishable. Names never authorize anything.
 */
@Data
public class BookingGroupDTO {
    /** Normalized key: trimmed, lowercased display name. */
    private String key;
    private String displayName;
    /** True when at least one record in the group has an account username. */
    private boolean hasAccount;
    /** Total records in this group across all pages. */
    private long total;
    /** Records on the current page of this group. */
    private List<BookingRecordDTO> records;
}
