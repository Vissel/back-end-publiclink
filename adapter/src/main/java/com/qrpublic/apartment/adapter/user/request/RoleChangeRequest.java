package com.qrpublic.apartment.adapter.user.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * Add one role to, or revoke one role from, an account.
 *
 * <p>
 * The operation is a single-membership set difference: it never replaces the
 * account's other roles. Granting a role the account already holds and revoking
 * one it does not hold both succeed as no-ops, which is what makes a
 * double-click
 * or a replayed request harmless.
 *
 * <p>
 * {@code actor} is the signed-in admin, taken from the gateway-forwarded
 * identity by the caller and never from anything the browser typed into a form.
 * The account service uses it for the self-guard and the audit line.
 */
@Data
public class RoleChangeRequest {

    @NotBlank
    private String userName;

    /** A canonical authority value; an unknown value is a 400. */
    @NotBlank
    private String role;

    @NotBlank
    private String actor;
}
