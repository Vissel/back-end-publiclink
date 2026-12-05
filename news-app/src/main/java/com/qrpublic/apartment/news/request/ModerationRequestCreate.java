package com.qrpublic.apartment.news.request;

import lombok.Data;

/**
 * An administrator's ask to the poster.
 *
 * <p>
 * {@code deadlineAt} is an ISO-8601 instant chosen explicitly in the dialog
 * (the
 * client converts the datetime it displayed, with its timezone, to UTC). There
 * is no server-side default: passing the deadline silently is what would make
 * an
 * automatic deletion surprising.
 *
 * <p>
 * {@code idempotencyKey} is optional. When present, a retried POST with the
 * same
 * key and the same payload returns the original request instead of failing with
 * "already pending"; the same key with a different payload is a conflict.
 */
@Data
public class ModerationRequestCreate {
    /** EDIT / DELETE */
    private String action;
    private String reason;
    /** ISO-8601 instant, e.g. 2026-12-31T17:00:00Z */
    private String deadlineAt;
    private Long expectedVersion;
    private String idempotencyKey;
}
