package com.qrpublic.apartment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * A browser's registration for out-of-tab notifications, as handed over by
 * PushSubscription.toJSON().
 * <p>
 * The endpoint is the identity: the browser keeps one endpoint per service
 * worker registration and only rotates the two keys, so upserting on endpoint
 * converges repeated subscribes from the same window onto one row.
 */
@Entity
@Table(name = "push_subscription")
@Getter
@Setter
@NoArgsConstructor
public class PushSubscription {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Recipient username, never a foreign key. Matched against the usernames a
     * notification was written for, which is what keeps a seller's browser from
     * hearing about an administrator's payment confirmation.
     */
    @Column(name = "username", nullable = false, length = 100)
    private String username;

    @Column(name = "endpoint", nullable = false, length = 512)
    private String endpoint;

    /**
     * Client ECDH public key, base64url: the payload is encrypted for this browser
     * alone.
     */
    @Column(name = "p256dh", nullable = false, length = 120)
    private String p256dh;

    /** Client auth secret, base64url. */
    @Column(name = "auth", nullable = false, length = 120)
    private String auth;

    @Column(name = "created_at", updatable = false)
    private Timestamp createdAt;

    /**
     * Last delivery the push service accepted; a subscription that stops answering
     * is deleted.
     */
    @Column(name = "last_seen_at")
    private Timestamp lastSeenAt;
}
