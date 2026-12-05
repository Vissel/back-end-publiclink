package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.exception.ApplicationException;

import java.util.Locale;

/**
 * The news module's own check that a caller may author a post.
 *
 * <p>
 * The gateway is the enforcement point: it restricts
 * {@code /news/api/v1/posts/**}
 * to the Admin, Badminton_Admin and WRITER authorities, and reaches this
 * service
 * only after that check. This is the second layer, for the case the layer above
 * cannot cover — a request that arrived at news-app on a port other than
 * through
 * the gateway, or a gateway redeployed behind an older jar. Refusing here costs
 * one
 * string comparison and makes "who may post" true inside this service as well
 * as
 * outside it.
 *
 * <p>
 * The authority names are repeated from the shared role registry on purpose.
 * {@code news-app} carries no dependency on the adapter module (its pom says
 * so: the
 * feature shares no DTOs with the other services), and adding one to compare
 * two
 * literals would be the worse trade. If a role is ever renamed, both places
 * change.
 *
 * <p>
 * Reading, voting and sharing are NOT gated here: those are public and live
 * under
 * {@code /api/v1/public/**}.
 */
final class NewsAuthorisation {

    /** Gateway-forwarded role list of the validated caller, comma-separated. */
    static final String ROLES_HEADER = "X-User-Roles";

    private static final String ROLE_ADMIN = "admin";
    private static final String ROLE_BADMINTON_ADMIN = "badminton_admin";
    private static final String ROLE_WRITER = "writer";

    private NewsAuthorisation() {
    }

    /**
     * Throws 403 unless {@code rolesHeader} names an authoring role.
     *
     * <p>
     * Absent or blank means the caller reached this service without a gateway
     * verdict, which is a refusal rather than an oversight: authoring needs an
     * account that was checked, not merely a username header.
     */
    static void requireAuthor(String rolesHeader) {
        if (!isAuthor(rolesHeader)) {
            throw new ApplicationException("This account is not allowed to publish posts.",
                    "NOT_AUTHORISED", 403);
        }
    }

    static boolean isAuthor(String rolesHeader) {
        if (rolesHeader == null || rolesHeader.isBlank()) {
            return false;
        }
        for (String role : rolesHeader.split(",")) {
            String candidate = role.trim().toLowerCase(Locale.ROOT);
            if (ROLE_ADMIN.equals(candidate) || ROLE_BADMINTON_ADMIN.equals(candidate)
                    || ROLE_WRITER.equals(candidate)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Throws 403 unless {@code rolesHeader} names an administrator.
     *
     * <p>
     * This is the guard for everything that acts on OTHER people's posts and
     * comments: deleting an arbitrary post, raising an edit/delete request,
     * restoring a deleted post, reading the audit log and moderating a comment.
     * A writer who happens to own a post does not pass this check — ownership is
     * a different question, answered by the domain.
     */
    static void requireAdmin(String rolesHeader) {
        if (!isAdmin(rolesHeader)) {
            throw new ApplicationException("Only an administrator can do this.", "NOT_ADMIN", 403);
        }
    }

    static boolean isAdmin(String rolesHeader) {
        if (rolesHeader == null || rolesHeader.isBlank()) {
            return false;
        }
        for (String role : rolesHeader.split(",")) {
            String candidate = role.trim().toLowerCase(Locale.ROOT);
            if (ROLE_ADMIN.equals(candidate) || ROLE_BADMINTON_ADMIN.equals(candidate)) {
                return true;
            }
        }
        return false;
    }
}
