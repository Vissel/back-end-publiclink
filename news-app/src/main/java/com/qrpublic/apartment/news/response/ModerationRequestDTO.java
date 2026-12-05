package com.qrpublic.apartment.news.response;

import lombok.Data;

/**
 * One moderation request on the admin management page.
 *
 * <p>
 * It carries both halves of the story: what was asked (action, reason,
 * deadline,
 * requester) and what happened (status, completed by whom and as which kind of
 * actor, when the worker actually ran). {@code deliveryStatus} is filled from
 * publiclink-app's delivery receipts when that call succeeds and is
 * {@code UNKNOWN} — never "sent" — when it does not.
 */
@Data
public class ModerationRequestDTO {
    private String uuid;
    private String postUuid;
    private String postTitle;
    private String postType;
    private boolean postDeleted;
    private String authorUsername;

    /** EDIT / DELETE */
    private String action;
    private String reason;
    private String requestedBy;
    private String createdAt;
    private String deadlineAt;

    private String status;
    private String completedBy;
    private String completedActorKind;
    private String completedAt;
    private String completionNote;
    /** When the deadline worker actually ran (null if it never had to). */
    private String executedAt;

    /** DELIVERED / PARTIAL / FAILED / PENDING / UNKNOWN */
    private String deliveryStatus;
    private Integer deliveryAttempts;
}
