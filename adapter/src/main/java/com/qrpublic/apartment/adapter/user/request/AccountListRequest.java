package com.qrpublic.apartment.adapter.user.request;

import lombok.Data;

import java.util.List;

/**
 * Paged, filtered search over identity accounts for the admin user-management
 * screen.
 *
 * <p>
 * Every filter is optional and blank means "no filter". {@code role} matches
 * membership in the account's FULL role set, not only its primary role, so
 * filtering WRITER still finds a seller who was granted writer.
 * {@code usernames} lets a caller restrict the search to names it resolved from
 * another store (the business row's email lives outside user_schema), and is
 * ANDed with the text filters.
 */
@Data
public class AccountListRequest {

    private int page;

    private int size;

    private String username;

    private String name;

    /** A canonical authority value from the role registry. */
    private String role;

    /** TRUE = active only, FALSE = inactive only, null = either. */
    private Boolean active;

    /** Restrict to these exact usernames; blank or empty means no restriction. */
    private List<String> usernames;
}
