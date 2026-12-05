package com.qrpublic.apartment.news.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * One news post or guideline. The vote tallies are denormalised on purpose:
 * up_count/down_count/score move by the deltas of each toggle so the two feed
 * sorts stay plain indexed ORDER BYs instead of aggregates.
 *
 * authorUsername comes from the gateway-forwarded X-User-ID only, never from
 * a body field; authorDisplayName is the name snapshot taken at write time.
 */
@Entity
@Table(name = "news_post")
@Getter
@Setter
@NoArgsConstructor
public class NewsPostEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Unguessable external id used in URLs and as the comment target id. */
    @Column(name = "uuid", nullable = false, length = 36, unique = true)
    private String uuid;

    /** NEWS / GUIDELINE */
    @Column(name = "post_type", nullable = false, length = 20)
    private String postType;

    @Column(name = "title", nullable = false, length = 300)
    private String title;

    @Column(name = "body", columnDefinition = "TEXT")
    private String body;

    @Column(name = "author_username", nullable = false, length = 100)
    private String authorUsername;

    /** Snapshot of the author's name at write time (card + hover content). */
    @Column(name = "author_display_name", length = 255)
    private String authorDisplayName;

    @Column(name = "up_count", nullable = false)
    private int upCount;

    @Column(name = "down_count", nullable = false)
    private int downCount;

    /** up_count - down_count, maintained by the vote domain in one tx. */
    @Column(name = "score", nullable = false)
    private int score;

    @Column(name = "share_count", nullable = false)
    private int shareCount;

    @Column(name = "deleted", nullable = false)
    private boolean deleted;

    @Column(name = "edited_at")
    private Timestamp editedAt;

    /**
     * Optimistic version of the CONTENT/lifecycle state, bumped by every
     * guarded content or deletion update. Deliberately not a JPA {@code @Version}:
     * the vote and share counters are moved by their own bulk UPDATEs, and an
     * automatic version bump there would turn unrelated concurrent votes into
     * failed edits. Writes here compare the value they were shown instead.
     */
    @Column(name = "version", nullable = false)
    private long version;

    /** Bumped only by a real title/body/media change; no-op saves leave it. */
    @Column(name = "content_revision", nullable = false)
    private int contentRevision;

    /** Last account that actually changed the content (may differ from author). */
    @Column(name = "last_edited_by", length = 100)
    private String lastEditedBy;

    /** Soft-deletion story; a deleted post renders only these fields. */
    @Column(name = "deleted_at")
    private Timestamp deletedAt;

    @Column(name = "deleted_by", length = 100)
    private String deletedBy;

    /** AUTHOR / ADMIN / SYSTEM (see ActorKind). */
    @Column(name = "deleted_actor_kind", length = 20)
    private String deletedActorKind;

    @Column(name = "deletion_reason", length = 2000)
    private String deletionReason;

    @Column(name = "deletion_reason_code", length = 40)
    private String deletionReasonCode;

    /**
     * Incremented on each delete; a stale restore must not resurrect a newer one.
     */
    @Column(name = "deletion_generation", nullable = false)
    private int deletionGeneration;

    /** Insert-only: written by the application, readable right after save. */
    @Column(name = "created_at", updatable = false)
    private Timestamp createdAt;
}
