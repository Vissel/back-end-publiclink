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

    /**
     * When true, {@code username} and {@code name} are matched as literal
     * substrings: the SQL LIKE wildcards {@code %} and {@code _} (and the
     * escape character itself) typed by the caller are escaped away rather than
     * treated as pattern operators. The admin user-management screen leaves this
     * false so its operators keep their wildcard search; the buyer-plan picker
     * sets it true so a name containing those characters cannot widen or break
     * the match.
     */
    private boolean literalSearch;
}
