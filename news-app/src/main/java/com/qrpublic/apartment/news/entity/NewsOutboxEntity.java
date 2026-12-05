package com.qrpublic.apartment.news.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * Transactional outbox row for one moderation-delivery fan-out.
 *
 * <p>
 * Written in the same transaction as the moderation request, so "the request
 * exists" and "somebody will try to deliver it" can never diverge. A dispatcher
 * picks due rows up later, calls publiclink-app's internal delivery endpoint
 * and retries with exponential backoff on its own schedule, which keeps a slow
 * or down notification/chat/email channel from holding the request transaction
 * or blocking the deadline.
 */
@Entity
@Table(name = "news_outbox")
@Getter
@Setter
@NoArgsConstructor
public class NewsOutboxEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "uuid", nullable = false, length = 36, unique = true)
    private String uuid;

    /** NEWS_MODERATION_REQUESTED / NEWS_MODERATION_TERMINAL today. */
    @Column(name = "event_type", nullable = false, length = 60)
    private String eventType;

    /** JSON body handed to the receiver verbatim. */
    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    /** PENDING / SENT / FAILED */
    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Timestamp nextAttemptAt;

    /** Lease owned by the dispatcher instance currently delivering the row. */
    @Column(name = "lease_until")
    private Timestamp leaseUntil;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private Timestamp createdAt;

    @Column(name = "updated_at", nullable = false)
    private Timestamp updatedAt;
}
