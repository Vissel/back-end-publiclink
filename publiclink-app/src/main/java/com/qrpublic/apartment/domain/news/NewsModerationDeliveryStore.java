package com.qrpublic.apartment.domain.news;

import com.qrpublic.apartment.entity.NewsModerationDelivery;
import com.qrpublic.apartment.repository.NewsModerationDeliveryRepository;
import com.qrpublic.apartment.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The durable half of moderation delivery: claiming a request UUID exactly
 * once.
 *
 * <p>
 * Kept separate from the orchestrating domain so the row is committed BEFORE
 * any
 * network or mail work starts. Holding a database transaction open across a
 * chat
 * call and an SMTP send would pin a connection for seconds per delivery and
 * would roll the receipt back if the last channel failed — leaving news-app to
 * retry a delivery that had actually partly succeeded.
 */
@Service
public class NewsModerationDeliveryStore {

    @Autowired
    private NewsModerationDeliveryRepository repository;

    @Autowired
    private UserRepository userRepository;

    @Transactional
    public Optional<NewsModerationDelivery> claim(Map<String, Object> payload) {
        String requestUuid = text(payload.get("requestUuid"));
        if (requestUuid == null) {
            throw new IllegalArgumentException("requestUuid is required.");
        }
        Optional<NewsModerationDelivery> existing = repository.findByRequestUuid(requestUuid);
        if (existing.isPresent()) {
            // Retry after an ambiguous failure: return the first receipt, never
            // notify the poster a second time.
            return existing;
        }
        Timestamp now = new Timestamp(System.currentTimeMillis());
        NewsModerationDelivery row = new NewsModerationDelivery();
        row.setRequestUuid(requestUuid);
        row.setPostUuid(text(payload.get("postUuid")));
        row.setPosterUsername(required(payload, "posterUsername"));
        row.setAction(required(payload, "action"));
        row.setReason(text(payload.get("reason")) == null ? "" : text(payload.get("reason")));
        row.setDeadlineAt(required(payload, "deadlineAt"));
        row.setRequestedBy(required(payload, "requestedBy"));
        row.setNotificationStatus("PENDING");
        row.setChatStatus("PENDING");
        row.setEmailStatus("PENDING");
        row.setAttempts(0);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        return Optional.of(repository.saveAndFlush(row));
    }

    @Transactional
    public NewsModerationDelivery record(Long id, String notificationStatus, String chatStatus,
            String emailStatus, String error) {
        NewsModerationDelivery row = repository.findById(id)
                .orElseThrow(() -> new IllegalStateException("Delivery receipt vanished: " + id));
        row.setNotificationStatus(notificationStatus);
        row.setChatStatus(chatStatus);
        row.setEmailStatus(emailStatus);
        row.setAttempts(row.getAttempts() + 1);
        row.setLastError(truncate(error, 1000));
        row.setUpdatedAt(new Timestamp(System.currentTimeMillis()));
        return repository.saveAndFlush(row);
    }

    @Transactional(readOnly = true)
    public Optional<NewsModerationDelivery> find(String requestUuid) {
        return repository.findByRequestUuid(requestUuid);
    }

    /**
     * The poster's contact address from the business row.
     *
     * <p>
     * Deliberately the publiclink-db row and not the user-service lookup: that
     * response also carries the password hash, and an email address is the only
     * field this path needs. A blank result is a normal state (accounts created
     * by hand have none) and the caller records SKIPPED_NO_CONTACT.
     */
    @Transactional(readOnly = true)
    public String emailOf(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        return userRepository.findByUserName(username)
                .map(user -> user.getEmail())
                .filter(email -> !email.isBlank())
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public List<NewsModerationDelivery> findMany(Collection<String> requestUuids) {
        return requestUuids == null || requestUuids.isEmpty() ? List.of()
                : repository.findByRequestUuidIn(requestUuids);
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static String required(Map<String, Object> payload, String key) {
        String value = text(payload.get(key));
        if (value == null) {
            throw new IllegalArgumentException(key + " is required.");
        }
        return value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
