package com.qrpublic.apartment.comment.controller;

import com.qrpublic.apartment.comment.exception.ApplicationException;

import java.util.Locale;

/**
 * The comment module's own role check for the moderation surface.
 *
 * <p>
 * The gateway already restricts {@code /comment/api/v1/admin/**} to the admin
 * authorities, and this is the second layer for exactly the case the first
 * cannot cover: a request that reached this service's port directly, or a
 * gateway running an older jar. Refusing here costs a string comparison and
 * makes
 * "only an administrator moderates comments" true inside this service too.
 *
 * <p>
 * The authority names are repeated from the shared role registry on purpose,
 * mirroring news-app: comment-app carries no dependency on the adapter module,
 * and adding one just to compare two literals would be the worse trade.
 */
final class CommentAuthorisation {

    /** Gateway-forwarded role list of the validated caller, comma-separated. */
    static final String ROLES_HEADER = "X-User-Roles";

    private static final String ROLE_ADMIN = "admin";
    private static final String ROLE_BADMINTON_ADMIN = "badminton_admin";

    private CommentAuthorisation() {
    }

    static void requireAdmin(String rolesHeader) {
        if (!isAdmin(rolesHeader)) {
            throw new ApplicationException("Only an administrator can moderate comments.", 403);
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
