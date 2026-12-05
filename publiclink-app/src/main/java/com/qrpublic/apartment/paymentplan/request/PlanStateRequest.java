package com.qrpublic.apartment.paymentplan.request;

import lombok.Data;

/**
 * Admin switch of one catalog plan between usable (ACTIVE) and off (INACTIVE).
 * Only an ACTIVE plan can be used; entries already assigned to sellers keep
 * working untouched.
 */
@Data
public class PlanStateRequest {
    private String planCode;
    /** ACTIVE or INACTIVE. */
    private String planState;
}
