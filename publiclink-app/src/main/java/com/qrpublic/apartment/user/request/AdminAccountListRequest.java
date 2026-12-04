package com.qrpublic.apartment.user.request;

import lombok.Data;

/**
 * Filters for the admin account list. Sent inside a {@code Pagination} body,
 * matching how the existing user list is posted.
 *
 * <p>
 * {@code role} matches an account HOLDING that role, so filtering WRITER still
 * returns a seller who was granted writer. {@code email} is answered from the
 * business row rather than the identity row, which is why it exists here and
 * not
 * in the account service's own request.
 */
@Data
public class AdminAccountListRequest {

    private String username;

    private String name;

    private String email;

    /** A canonical authority value, or blank for "any role". */
    private String role;

    /** TRUE = active only, FALSE = inactive only, null = either. */
    private Boolean active;
}
