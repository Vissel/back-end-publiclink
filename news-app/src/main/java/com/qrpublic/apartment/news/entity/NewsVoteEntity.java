package com.qrpublic.apartment.news.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * One viewer's current reaction on one post: +1 (up) or -1 (down). The
 * (post_id, username) unique pair is what makes the vote a toggle — a second
 * identical click deletes the row, an opposite click flips it — instead of an
 * append-only tally.
 *
 * Liking needs no account, so the viewer half of that pair is a key rather than
 * a
 * login; see {@link #username}.
 */
@Entity
@Table(name = "news_vote")
@Getter
@Setter
@NoArgsConstructor
public class NewsVoteEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "post_id", nullable = false)
    private Long postId;

    /**
     * The resolved voter key: a signed-in viewer's gateway-forwarded username, or
     * an anonymous viewer's browser token as {@code dev:<uuid>}. Never read from
     * the request body, and never a raw client header — {@code NewsVoterIdentity}
     * validates and prefixes it. The {@code dev:} form is why one account and one
     * browser token can never claim the same row.
     */
    @Column(name = "username", nullable = false, length = 100)
    private String username;

    @Column(name = "vote", nullable = false)
    private int vote;

    @Column(name = "created_at", updatable = false)
    private Timestamp createdAt;
}
