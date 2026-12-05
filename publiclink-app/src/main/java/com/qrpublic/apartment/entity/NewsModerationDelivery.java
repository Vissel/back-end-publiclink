package com.qrpublic.apartment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * Receiving-side record of one news moderation delivery attempt.
 *
 * <p>
 * The unique {@code requestUuid} is what makes a retried delivery idempotent:
 * news-app's outbox may call again after an ambiguous failure, and the second
 * call must return the existing receipt instead of notifying the poster twice.
 *
 * <p>
 * Each channel has its own status because they fail independently: the in-app
 * notification and the chat message can both land while the poster simply has
 * no email address, and the admin page has to be able to say so.
 */
@Entity
@Table(name = "news_moderation_delivery")
@Getter
@Setter
@NoArgsConstructor
public class NewsModerationDelivery {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "request_uuid", nullable = false, length = 36, unique = true)
    private String requestUuid;

    @Column(name = "post_uuid", length = 36)
    private String postUuid;

    @Column(name = "poster_username", nullable = false, length = 100)
    private String posterUsername;

    /** EDIT / DELETE */
    @Column(name = "action", nullable = false, length = 10)
    private String action;

    @Column(name = "reason", nullable = false, length = 2000)
    private String reason;

    /** ISO-8601 instant, kept as text: this row is a receipt, not a clock. */
    @Column(name = "deadline_at", nullable = false, length = 40)
    private String deadlineAt;

    @Column(name = "requested_by", nullable = false, length = 100)
    private String requestedBy;

    /** DELIVERED / FAILED / SKIPPED_NO_CONTACT / PENDING */
    @Column(name = "notification_status", nullable = false, length = 20)
    private String notificationStatus;

    @Column(name = "chat_status", nullable = false, length = 20)
    private String chatStatus;

    @Column(name = "email_status", nullable = false, length = 20)
    private String emailStatus;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private Timestamp createdAt;

    @Column(name = "updated_at", nullable = false)
    private Timestamp updatedAt;

    /** One overall verdict for the list view, derived from the three channels. */
    public String overallStatus() {
        int delivered = 0;
        boolean failed = false;
        for (String status : new String[] { notificationStatus, chatStatus, emailStatus }) {
            if ("DELIVERED".equals(status)) {
                delivered++;
            } else if ("FAILED".equals(status)) {
                failed = true;
            }
        }
        if (delivered == 3) {
            return "DELIVERED";
        }
        if (delivered > 0) {
            return "PARTIAL";
        }
        return failed ? "FAILED" : "PENDING";
    }
}
