package com.qrpublic.apartment.adapter.user.response;

import lombok.Data;

import java.util.List;

/**
 * One identity account as the admin user-management screen needs it: the
 * credential-free half of {@code user_tbl} plus the account's complete role
 * set.
 *
 * <p>
 * Deliberately absent: the password hash, the username of who granted what, and
 * anything from the business database. Email and business type are joined in by
 * the caller that owns them, so this DTO stays the account service's own view.
 */
@Data
public class AccountDTO {

    private String userId;

    private String username;

    private String fullName;

    /**
     * Every granted role, primary role first. Never empty for a row this service
     * produced: an account with no {@code user_role_tbl} rows yet still reports
     * its legacy {@code user_tbl.role}.
     */
    private List<String> roles;

    /** The compatibility projection stored in {@code user_tbl.role}. */
    private String primaryRole;

    private Boolean active;

    private Boolean mustChangePassword;

    /** Epoch millis, so no date formatting is imposed on the wire. */
    private Long createdAt;
}
