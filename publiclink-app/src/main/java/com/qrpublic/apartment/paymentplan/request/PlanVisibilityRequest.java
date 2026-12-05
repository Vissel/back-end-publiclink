package com.qrpublic.apartment.paymentplan.request;

import lombok.Data;

/**
 * Admin switch that shows or hides one catalog plan. Purely a display decision:
 * a hidden plan disappears from the listings for everyone but keeps behaving
 * exactly as before, so an order already opened against it still completes.
 */
@Data
public class PlanVisibilityRequest {
    private String planCode;
    /** true hides the entry from the plan listings. */
    private Boolean hidden;
}
