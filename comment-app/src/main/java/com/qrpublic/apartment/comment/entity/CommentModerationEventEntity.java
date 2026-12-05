package com.qrpublic.apartment.comment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * Append-only audit row of a moderator action on a comment.
 *
 * <p>
 * The comment row keeps only its LATEST deletion (that is what readers see), so
 * this table is what makes the moderation story reviewable: who removed it, as
 * which kind of actor, when, and with what reason. Rows are never updated or
 * deleted.
 */
@Entity
@Table(name = "comment_moderation_event")
@Getter
@Setter
@NoArgsConstructor
public class CommentModerationEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "uuid", nullable = false, length = 36, unique = true)
    private String uuid;

    @Column(name = "comment_id", nullable = false)
    private Long commentId;

    /** DELETED_BY_MODERATOR / DELETED_BY_AUTHOR / REASON_UPDATED */
    @Column(name = "event_type", nullable = false, length = 40)
    private String eventType;

    @Column(name = "actor_username", length = 100)
    private String actorUsername;

    /** AUTHOR / ADMIN */
    @Column(name = "actor_kind", nullable = false, length = 20)
    private String actorKind;

    @Column(name = "detail", length = 2000)
    private String detail;

    @Column(name = "occurred_at", nullable = false)
    private Timestamp occurredAt;
}
