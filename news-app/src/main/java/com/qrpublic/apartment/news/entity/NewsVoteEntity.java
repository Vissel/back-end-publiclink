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

    /** From the gateway-forwarded X-User-ID only; never from the body. */
    @Column(name = "username", nullable = false, length = 100)
    private String username;

    @Column(name = "vote", nullable = false)
    private int vote;

    @Column(name = "created_at", updatable = false)
    private Timestamp createdAt;
}
