package com.qrpublic.apartment.user.request;

import lombok.Data;

/**
 * Grant one role to, or revoke one role from, an account.
 *
 * <p>
 * One role per request, deliberately: a list would make "add WRITER" and "set
 * the
 * roles to exactly this" indistinguishable, and the second one is how an admin
 * ends up silently dropping SELLER from a seller who was only meant to gain
 * writer. The UI drives both add and revoke through this same shape.
 *
 * <p>
 * The acting admin is never taken from the body; it comes from the
 * gateway-forwarded identity, so a caller cannot claim to be somebody else.
 */
@Data
public class AdminRoleRequest {

    private String username;

    /**
     * A canonical authority value: Admin, Badminton_Admin, SELLER, BUYER, WRITER.
     */
    private String role;
}
