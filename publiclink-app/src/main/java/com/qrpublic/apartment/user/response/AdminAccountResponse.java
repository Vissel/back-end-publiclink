package com.qrpublic.apartment.user.response;

import lombok.Data;

import java.util.List;

/**
 * One row of the admin account list: the identity record the account service
 * owns, joined with what the business row adds.
 *
 * <p>
 * {@code roles} is the whole granted set, so an account that is both SELLER and
 * WRITER shows both and each can be revoked on its own. {@code hasBusinessRow}
 * tells the admin why a row has no email: administrators intentionally have no
 * business record, and a missing one is not a data problem.
 */
@Data
public class AdminAccountResponse {

    private String username;

    private String name;

    private String email;

    /** Every granted authority, primary role first. */
    private List<String> roles;

    private String primaryRole;

    private Boolean active;

    private Boolean mustChangePassword;

    /** Creation instant of the identity, epoch millis. */
    private Long createdAt;

    /** SELLER / BUYER from the business row, null when there is none. */
    private String businessType;

    private Boolean hasBusinessRow;
}
