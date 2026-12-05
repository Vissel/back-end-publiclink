package com.qrpublic.apartment.domain.news;

import com.qrpublic.apartment.core.service.CoreNotificationService;
import com.qrpublic.apartment.entity.NewsModerationDelivery;
import com.qrpublic.apartment.integration.ChatMessageClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Fan-out of one news moderation ask to the poster: in-app notification, chat
 * system message, and email when the account has an address.
 *
 * <p>
 * Three properties matter here and each one is load-bearing:
 * <ul>
 * <li><b>Idempotent</b> — the request UUID is claimed once. A retry after an
 * ambiguous failure returns the existing receipt instead of notifying
 * twice.</li>
 * <li><b>Independent channels</b> — one failing does not stop the others, and
 * each gets its own status. A poster with no email is
 * {@code SKIPPED_NO_CONTACT}, not a failure of the notification.</li>
 * <li><b>No secrets, no credential material</b> — the email is read from the
 * business row and never returned to the browser; SMTP acceptance is recorded
 * as
 * "accepted by the server", which is not the same as "the poster read it".</li>
 * </ul>
 *
 * <p>
 * The popup the poster sees is not delivered here: it is their own
 * authenticated
 * read of {@code /news/api/v1/me/moderation-requests} when they open the news
 * page, which is why a delivery failure never changes whether the ask exists or
 * when it expires.
 */
@Slf4j
@Component
public class NewsModerationDeliveryDomain {

    private static final String TARGET_TYPE = "NEWS_MODERATION";

    @Autowired
    private NewsModerationDeliveryStore store;

    @Autowired
    private CoreNotificationService coreNotificationService;

    @Autowired
    private ChatMessageClient chatMessageClient;

    @Autowired(required = false)
    private JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String mailFrom;

    @Value("${publiclink.news-public-url:}")
    private String newsPublicUrl;

    public DeliveryReceipt deliver(Map<String, Object> payload) {
        NewsModerationDelivery claimed = store.claim(payload)
                .orElseThrow(() -> new IllegalArgumentException("A delivery payload is required."));
        if (claimed.getAttempts() > 0 || alreadySettled(claimed)) {
            // A retry: the first attempt already owns the outcome.
            return toReceipt(claimed);
        }

        String title = title(claimed);
        String message = message(claimed);

        String notificationStatus = notifyInApp(claimed, title, message);
        String chatStatus = sendChat(claimed, message);
        String emailStatus = sendEmail(claimed, title, message);

        String error = "FAILED".equals(notificationStatus) || "FAILED".equals(chatStatus)
                || "FAILED".equals(emailStatus) ? "one or more channels failed" : null;
        NewsModerationDelivery recorded = store.record(claimed.getId(), notificationStatus, chatStatus,
                emailStatus, error);
        log.info("Moderation delivery {}: notification={}, chat={}, email={}", claimed.getRequestUuid(),
                notificationStatus, chatStatus, emailStatus);
        return toReceipt(recorded);
    }

    public DeliveryReceipt receipt(String requestUuid) {
        return store.find(requestUuid).map(this::toReceipt).orElse(null);
    }

    public List<DeliveryReceipt> receipts(List<String> requestUuids) {
        return store.findMany(requestUuids).stream().map(this::toReceipt).toList();
    }

    // ------------------------------------------------------------------ channels

    private String notifyInApp(NewsModerationDelivery row, String title, String message) {
        try {
            coreNotificationService.notifyUsernames(List.of(row.getPosterUsername()), title, message,
                    TARGET_TYPE, row.getRequestedBy(), TARGET_TYPE, row.getRequestUuid());
            return "DELIVERED";
        } catch (RuntimeException e) {
            log.warn("In-app notification for {} failed: {}", row.getRequestUuid(), e.getMessage());
            return "FAILED";
        }
    }

    private String sendChat(NewsModerationDelivery row, String message) {
        try {
            // The dedupe key is the request plus the channel: a retry of this
            // delivery can never append the same warning twice in the thread.
            chatMessageClient.sendSystemMessageStrict(row.getPosterUsername(), message,
                    "NEWS_MODERATION:" + row.getRequestUuid())
                    .block(Duration.ofSeconds(5));
            return "DELIVERED";
        } catch (RuntimeException e) {
            log.warn("Chat message for moderation ask failed: {}", e.getMessage());
            return "FAILED";
        }
    }

    private String sendEmail(NewsModerationDelivery row, String title, String message) {
        String email = store.emailOf(row.getPosterUsername());
        if (email == null) {
            return "SKIPPED_NO_CONTACT";
        }
        if (mailSender == null) {
            log.warn("No mail sender configured; moderation email skipped");
            return "FAILED";
        }
        try {
            SimpleMailMessage mail = new SimpleMailMessage();
            if (mailFrom != null && !mailFrom.isBlank()) {
                mail.setFrom(mailFrom);
            }
            mail.setTo(email);
            mail.setSubject(title);
            mail.setText(message + "\n\n" + link(row));
            mailSender.send(mail);
            return "DELIVERED";
        } catch (RuntimeException e) {
            log.warn("Moderation email to {} failed: {}", email, e.getMessage());
            return "FAILED";
        }
    }

    // -------------------------------------------------------------------- text

    private static boolean alreadySettled(NewsModerationDelivery row) {
        return "DELIVERED".equals(row.getNotificationStatus())
                || "DELIVERED".equals(row.getChatStatus())
                || "DELIVERED".equals(row.getEmailStatus());
    }

    private static String title(NewsModerationDelivery row) {
        return "EDIT".equals(row.getAction())
                ? "Yeu cau chinh sua bai viet / Edit requested"
                : "Yeu cau xoa bai viet / Delete requested";
    }

    private static String message(NewsModerationDelivery row) {
        String action = "EDIT".equals(row.getAction())
                ? "Please revise the post (ban can chinh sua bai viet)."
                : "Please delete the post (ban can xoa bai viet).";
        return action + "\n"
                + "Ly do / Reason: " + row.getReason() + "\n"
                + "Han / Deadline: " + row.getDeadlineAt() + "\n"
                + "Neu qua han ma chua co hanh dong, bai viet se bi xoa tu dong.\n"
                + "If nothing is done before the deadline, the post is deleted automatically.";
    }

    private String link(NewsModerationDelivery row) {
        if (newsPublicUrl == null || newsPublicUrl.isBlank() || row.getPostUuid() == null) {
            return "";
        }
        String base = newsPublicUrl.endsWith("/")
                ? newsPublicUrl.substring(0, newsPublicUrl.length() - 1)
                : newsPublicUrl;
        return base + "/news/" + row.getPostUuid();
    }

    private DeliveryReceipt toReceipt(NewsModerationDelivery row) {
        return new DeliveryReceipt(row.getRequestUuid(), row.overallStatus(), row.getAttempts(),
                row.getNotificationStatus(), row.getChatStatus(), row.getEmailStatus());
    }

    /** What the admin management page shows per request. */
    public record DeliveryReceipt(String requestUuid, String status, int attempts,
            String notificationStatus, String chatStatus, String emailStatus) {
    }
}
