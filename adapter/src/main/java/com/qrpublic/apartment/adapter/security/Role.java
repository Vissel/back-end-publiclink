package com.qrpublic.apartment.adapter.security;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The single source of truth for every role in the system.
 *
 * <p>
 * The gateway authenticates a caller by turning the roles it reads from the
 * account service into Spring Security authorities, and those authorities are
 * compared case-sensitively by {@code hasAnyAuthority(...)}. The values below
 * are therefore NOT free to be prettified: they are exactly what
 * {@code user_schema.user_tbl.role} and {@code user_role_tbl.role} already hold
 * in every environment, because existing writers such as
 * {@code UserType.SELLER.name()} and {@code UserAuthenTokenRequest.setRole}
 * produced them. {@link #getAuthority()} is the only string that may ever be
 * written to the database or put in a JWT.
 *
 * <p>
 * An account holds a SET of these roles. Exactly one is also stored as
 * {@code user_tbl.role}: the primary role, which stays first in every returned
 * list so that older readers (the JWT {@code role} claim, the frontend's
 * {@code userRole}, workspace routing) keep seeing what they saw before.
 */
public enum Role {

    /** Full workspace administrator. */
    ADMIN("Admin"),

    /**
     * Administrator of the badminton product only, treated as an admin by the
     * gateway.
     */
    BADMINTON_ADMIN("Badminton_Admin"),

    /** Business actor that owns sale environments. */
    SELLER("SELLER"),

    /** Business actor that buys a plan and books. */
    BUYER("BUYER"),

    /**
     * May author news posts. Additive: a seller normally holds SELLER and WRITER.
     */
    WRITER("WRITER");

    /**
     * Precedence used when the primary role is recomputed after a revoke, and to
     * pick a landing workspace out of a role set. Admin outranks everything
     * because the admin workspace is the only one that can act on behalf of
     * others; a business role outranks WRITER because WRITER is a capability,
     * not a workspace.
     */
    private static final Role[] PRECEDENCE = { ADMIN, BADMINTON_ADMIN, SELLER, BUYER, WRITER };

    private final String authority;

    Role(String authority) {
        this.authority = authority;
    }

    /** The stored / wire value. Never lowercase this. */
    public String getAuthority() {
        return authority;
    }

    /**
     * Resolves a stored or user-typed value, ignoring case and surrounding
     * space. An unknown value returns empty rather than throwing, so callers can
     * turn it into their own 400.
     */
    public static Optional<Role> fromAuthority(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String candidate = raw.trim();
        if (candidate.isEmpty()) {
            return Optional.empty();
        }
        // Tolerate the ROLE_ prefix some Spring Security setups introduce.
        if (candidate.toUpperCase(Locale.ROOT).startsWith("ROLE_")) {
            candidate = candidate.substring("ROLE_".length());
        }
        for (Role role : values()) {
            if (role.authority.equalsIgnoreCase(candidate)) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }

    /** True when the value names a known role. */
    public static boolean isKnown(String raw) {
        return fromAuthority(raw).isPresent();
    }

    /**
     * Expands a set of stored values into canonical authorities, dropping
     * unknown and blank entries and preserving order. Use this before writing a
     * roles list into a JWT so one bad row cannot poison the others.
     */
    public static List<String> canonicalAuthorities(Collection<String> rawRoles) {
        if (rawRoles == null || rawRoles.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String raw : rawRoles) {
            fromAuthority(raw).ifPresent(role -> out.add(role.authority));
        }
        return new ArrayList<>(out);
    }

    /** Whether any of {@code authorities} grants {@code role}. */
    public static boolean grants(Collection<String> authorities, Role role) {
        if (authorities == null || role == null) {
            return false;
        }
        for (String authority : authorities) {
            if (role.equals(fromAuthority(authority).orElse(null))) {
                return true;
            }
        }
        return false;
    }

    /** Whether any of {@code authorities} grants at least one of {@code roles}. */
    public static boolean grantsAny(Collection<String> authorities, Role... roles) {
        if (roles == null) {
            return false;
        }
        for (Role role : roles) {
            if (grants(authorities, role)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The highest-precedence member of a role set, or empty when nothing in it
     * is a known role. Callers use this to recompute {@code user_tbl.role} after
     * a revoke, and the frontend uses the same order to pick a workspace.
     */
    public static Optional<Role> highestPrecedence(Collection<String> authorities) {
        for (Role candidate : PRECEDENCE) {
            if (grants(authorities, candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /** The two authorities the gateway treats as admin, for its matchers. */
    public static String[] adminAuthorities() {
        return new String[] { ADMIN.authority, BADMINTON_ADMIN.authority };
    }

    /**
     * Authorities allowed to author news posts.
     *
     * <p>
     * Both admin authorities are included, not just Admin: the gateway already
     * treats Badminton_Admin as an administrator on every other admin route,
     * including the news guideline route. Leaving it out would let that account
     * publish a pinned guideline and then refuse its ordinary post.
     */
    public static String[] newsAuthorAuthorities() {
        return new String[] { ADMIN.authority, BADMINTON_ADMIN.authority, WRITER.authority };
    }

    /** Every authority in precedence order; what an admin role picker lists. */
    public static List<String> allAuthorities() {
        return Arrays.stream(PRECEDENCE).map(Role::getAuthority).toList();
    }
}
