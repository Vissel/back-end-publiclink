package com.qrpublic.apartment.news.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * Append-only audit row of one thing that happened to a post.
 *
 * <p>
 * Events are never updated or deleted: they are the answer to "who asked for
 * this, who acted, and when" on the admin management page, including the actor
 * KIND, so a poster's own edit, an admin cleanup and the deadline worker are
 * distinguishable even when they touch the same post in the same minute.
 */
@Entity
@Table(name = "news_post_event")
@Getter
@Setter
@NoArgsConstructor
public class NewsPostEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "uuid", nullable = false, length = 36, unique = true)
    private String uuid;

    @Column(name = "post_id", nullable = false)
    private Long postId;

    /**
     * CREATED / EDITED / DELETED / RESTORED / MODERATION_REQUESTED /
     * MODERATION_FULFILLED / MODERATION_TERMINATED / AUTO_DELETED.
     */
    @Column(name = "event_type", nullable = false, length = 40)
    private String eventType;

    @Column(name = "actor_username", length = 100)
    private String actorUsername;

    /** AUTHOR / ADMIN / SYSTEM */
    @Column(name = "actor_kind", nullable = false, length = 20)
    private String actorKind;

    @Column(name = "detail", length = 2000)
    private String detail;

    @Column(name = "occurred_at", nullable = false)
    private Timestamp occurredAt;
}
