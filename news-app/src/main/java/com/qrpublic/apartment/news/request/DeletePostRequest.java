package com.qrpublic.apartment.news.request;

import lombok.Data;

/**
 * A delete plus its reason.
 *
 * <p>
 * The reason is what the post's direct link shows afterwards, so it is required
 * (the dialog prefills the default text and the poster may replace it). It is
 * stored as plain text capped at 2,000 characters.
 *
 * <p>
 * {@code expectedVersion} makes the delete safe against a concurrent edit or a
 * concurrent delete: a stale value is a 409, a repeated delete is idempotent.
 */
@Data
public class DeletePostRequest {
    private String reason;
    /** INAPPROPRIATE / CUSTOM / ADMIN_REMOVED / MODERATION_DEADLINE_MISSED */
    private String reasonCode;
    private Long expectedVersion;
}
