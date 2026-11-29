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

    /** Insert-only: written by the application, readable right after save. */
    @Column(name = "created_at", updatable = false)
    private Timestamp createdAt;
}
