package com.qrpublic.apartment.yoga.request;

import lombok.Data;

/**
 * Explicit target of a yoga buyer-plan creation. The seller either selects an
 * existing account ({@link #MODE_EXISTING}) or, only after the search came back
 * empty and they confirmed it, asks for a brand-new account
 * ({@link #MODE_NEW}). There is deliberately no implicit default: a missing or
 * blank mode is a 400, never a silent create-or-reset on a name typed into the
 * buyer box.
 */
@Data
public class PlanAccountRequest {

    public static final String MODE_EXISTING = "EXISTING";
    public static final String MODE_NEW = "NEW";

    /** {@link #MODE_EXISTING} or {@link #MODE_NEW}. */
    private String mode;

    /** EXISTING: the identity service's account id, re-resolved server-side. */
    private String userId;

    /** EXISTING: the canonical login; still re-resolved, never trusted blindly. */
    private String username;

    /** NEW: the full name the seller typed and confirmed for the new account. */
    private String fullName;

    public boolean isExisting() {
        return MODE_EXISTING.equalsIgnoreCase(mode);
    }

    public boolean isNew() {
        return MODE_NEW.equalsIgnoreCase(mode);
    }
}
