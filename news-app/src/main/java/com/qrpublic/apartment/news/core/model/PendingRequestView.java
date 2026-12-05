package com.qrpublic.apartment.news.core.model;

import java.sql.Timestamp;

/**
 * The moderation ask currently standing against one post, in the shape both the
 * news page and the management page need.
 *
 * <p>
 * Deliberately small: the poster sees what was asked, why and by when; the
 * admin page reads the full request rows through its own endpoints.
 */
public record PendingRequestView(String uuid, String action, String reason, String requestedBy,
                Timestamp deadlineAt) {
}
