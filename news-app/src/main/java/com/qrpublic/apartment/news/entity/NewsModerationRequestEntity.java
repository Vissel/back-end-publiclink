package com.qrpublic.apartment.news.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * An administrator asking the original poster to EDIT or DELETE a post before
 * a deadline, plus the outcome of that ask.
 *
 * <p>
 * At most one request may be pending per post. That is enforced twice: the
 * unique {@code pendingKey} column (the post id while PENDING, NULL once
 * terminal — both MySQL and H2 allow many NULLs under a unique index) and the
 * POST-then-REQUEST lock order of the mutation path.
 *
 * <p>
 * {@code baselineContentRevision} is the content revision at request time.
 * An EDIT is fulfilled only when the revision moved past it through an edit by
 * the original author; anything else (no-op save, admin editing someone else's
 * post) leaves the request pending and the deadline worker deletes the post.
 */
@Entity
@Table(name = "news_moderation_request")
@Getter
@Setter
@NoArgsConstructor
public class NewsModerationRequestEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "uuid", nullable = false, length = 36, unique = true)
    private String uuid;

    @Column(name = "post_id", nullable = false)
    private Long postId;

    /** EDIT / DELETE */
    @Column(name = "action", nullable = false, length = 10)
    private String action;

    @Column(name = "reason", nullable = false, length = 2000)
    private String reason;

    /** Admin username that raised the request. */
    @Column(name = "requested_by", nullable = false, length = 100)
    private String requestedBy;

    @Column(name = "deadline_at", nullable = false)
    private Timestamp deadlineAt;

    @Column(name = "created_at", nullable = false)
    private Timestamp createdAt;

    /**
     * PENDING / FULFILLED_EDIT / FULFILLED_DELETE / TERMINATED_BY_DELETE /
     * AUTO_DELETED
     */
    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "baseline_content_revision", nullable = false)
    private int baselineContentRevision;

    @Column(name = "baseline_post_version", nullable = false)
    private long baselinePostVersion;

    /** Post id while this request is the post's one pending request; else NULL. */
    @Column(name = "pending_key")
    private Long pendingKey;

    @Column(name = "completed_by", length = 100)
    private String completedBy;

    /** AUTHOR / ADMIN / SYSTEM */
    @Column(name = "completed_actor_kind", length = 20)
    private String completedActorKind;

    @Column(name = "completed_at")
    private Timestamp completedAt;

    @Column(name = "completion_note", length = 500)
    private String completionNote;

    /** When the worker actually ran (deadline is when it was due). */
    @Column(name = "executed_at")
    private Timestamp executedAt;

    /** Caller-scoped retry key; unique per requester. */
    @Column(name = "idempotency_key", length = 80)
    private String idempotencyKey;
}
