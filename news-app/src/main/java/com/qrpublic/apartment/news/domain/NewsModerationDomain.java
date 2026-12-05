package com.qrpublic.apartment.news.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.qrpublic.apartment.news.convertor.NewsConvertor;
import com.qrpublic.apartment.news.core.model.ModerationAction;
import com.qrpublic.apartment.news.core.model.ModerationStatus;
import com.qrpublic.apartment.news.core.service.CoreNewsService;
import com.qrpublic.apartment.news.core.service.NewsClock;
import com.qrpublic.apartment.news.entity.NewsModerationRequestEntity;
import com.qrpublic.apartment.news.entity.NewsPostEntity;
import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.response.ModerationRequestDTO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Moderation asks: an administrator requiring the poster to edit or delete a
 * post before a deadline, and the poster's inbox of those asks.
 *
 * <p>
 * The rules that make this predictable:
 * <ul>
 * <li>One pending ask per post. A second one is a 409, never a stack of
 * contradictory deadlines.</li>
 * <li>The deadline is always an explicit future instant chosen by the admin; no
 * default is silently filled in, because the consequence of it passing is an
 * automatic deletion.</li>
 * <li>The requester's {@code idempotencyKey} makes a retried POST return the
 * original ask instead of failing or duplicating it. Reusing the same key for a
 * different payload is a conflict.</li>
 * <li>Delivery (notification, chat, email) is enqueued in the same transaction,
 * so an ask can never exist without somebody trying to deliver it.</li>
 * </ul>
 */
@Slf4j
@Component
public class NewsModerationDomain {

    private static final int MAX_REASON_LENGTH = 2000;
    private static final int MAX_IDEMPOTENCY_KEY = 80;

    @Autowired
    private CoreNewsService coreNewsService;

    @Autowired
    private NewsClock clock;

    @Autowired
    private ObjectMapper objectMapper;

    /**
     * Creates one moderation ask and returns it. The admin's role was checked
     * before this method ran; ownership is irrelevant here because admins act on
     * other people's posts by definition.
     */
    public ModerationRequestDTO request(String postUuid, String actionRaw, String rawReason,
            String deadlineIso, Long expectedVersion, String idempotencyKey, String admin) {
        if (admin == null || admin.isBlank()) {
            throw new ApplicationException("Authentication is required.", "UNAUTHENTICATED", 401);
        }
        NewsPostEntity post = coreNewsService.findPostByUuid(postUuid)
                .orElseThrow(() -> new ApplicationException("Post not found.", "POST_NOT_FOUND", 404));
        ModerationAction action = ModerationAction.from(actionRaw);
        if (action == null) {
            throw new IllegalArgumentException("action must be EDIT or DELETE.");
        }
        String reason = rawReason == null ? "" : rawReason.trim();
        if (reason.isEmpty()) {
            throw new IllegalArgumentException("A reason is required.");
        }
        if (reason.length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException(
                    "The reason is longer than " + MAX_REASON_LENGTH + " characters.");
        }
        Timestamp deadline = parseDeadline(deadlineIso);
        if (expectedVersion == null) {
            throw new ApplicationException(
                    "Reload the post before requesting moderation.", "RELOAD_REQUIRED", 428);
        }
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim();
        if (key != null && key.length() > MAX_IDEMPOTENCY_KEY) {
            throw new IllegalArgumentException("The idempotency key is too long.");
        }

        if (key != null) {
            NewsModerationRequestEntity existing = coreNewsService
                    .findRequestByKey(admin, key).orElse(null);
            if (existing != null) {
                if (!existing.getPostId().equals(post.getId())
                        || !existing.getAction().equals(action.name())
                        || !existing.getReason().equals(reason)
                        || !existing.getDeadlineAt().equals(deadline)) {
                    throw new ApplicationException(
                            "This request key was already used for a different request.",
                            "IDEMPOTENCY_CONFLICT", 409);
                }
                return toDTO(existing, post);
            }
        }

        String requestUuid = java.util.UUID.randomUUID().toString();
        String payload = buildPayload(requestUuid, post, action, reason, deadline, admin);
        NewsModerationRequestEntity saved = coreNewsService.createRequest(post.getId(), action, reason,
                admin, deadline, expectedVersion, key, requestUuid, payload);
        log.info("Moderation {} requested on post {} by {} due {}", action, post.getUuid(), admin,
                deadline.toInstant());
        return toDTO(saved, post);
    }

    /** The poster's open asks, soonest deadline first. */
    public List<ModerationRequestDTO> pendingForAuthor(String author, int page, int size) {
        List<NewsModerationRequestEntity> rows = coreNewsService.findPendingForAuthor(author, page, size);
        Map<Long, NewsPostEntity> posts = postsByIds(rows);
        return rows.stream().map(row -> toDTO(row, posts.get(row.getPostId()))).toList();
    }

    public long countPendingForAuthor(String author) {
        return coreNewsService.countPendingForAuthor(author);
    }

    /** Everything that was asked, for the admin log. */
    public List<ModerationRequestDTO> adminLog(String statusFilter, String actionFilter, int page, int size) {
        List<NewsModerationRequestEntity> rows = coreNewsService.findAdminRequests(statusFilter,
                actionFilter, page, size);
        Map<Long, NewsPostEntity> posts = postsByIds(rows);
        return rows.stream().map(row -> toDTO(row, posts.get(row.getPostId()))).toList();
    }

    public long countAdminLog(String statusFilter, String actionFilter) {
        return coreNewsService.countAdminRequests(statusFilter, actionFilter);
    }

    /** Every ask ever raised against one post. */
    public List<ModerationRequestDTO> forPost(String postUuid) {
        NewsPostEntity post = coreNewsService.findPostByUuid(postUuid)
                .orElseThrow(() -> new ApplicationException("Post not found.", "POST_NOT_FOUND", 404));
        return coreNewsService.findRequestsForPost(post.getId()).stream()
                .map(row -> toDTO(row, post))
                .toList();
    }

    private Map<Long, NewsPostEntity> postsByIds(List<NewsModerationRequestEntity> rows) {
        Map<Long, NewsPostEntity> byId = new HashMap<>();
        if (rows.isEmpty()) {
            return byId;
        }
        List<Long> ids = rows.stream().map(NewsModerationRequestEntity::getPostId).distinct().toList();
        for (NewsPostEntity post : coreNewsService.findPostsByIds(ids)) {
            byId.put(post.getId(), post);
        }
        return byId;
    }

    private static ModerationRequestDTO toDTO(NewsModerationRequestEntity request, NewsPostEntity post) {
        return NewsConvertor.toDTO(request,
                post == null ? null : post.getUuid(),
                post == null ? null : post.getTitle(),
                post == null ? null : post.getPostType(),
                post != null && post.isDeleted(),
                post == null ? null : post.getAuthorUsername());
    }

    private Timestamp parseDeadline(String deadlineIso) {
        if (deadlineIso == null || deadlineIso.isBlank()) {
            throw new IllegalArgumentException("A deadline is required.");
        }
        Instant instant;
        try {
            instant = Instant.parse(deadlineIso.trim());
        } catch (DateTimeParseException e) {
            try {
                instant = java.time.OffsetDateTime.parse(deadlineIso.trim()).toInstant();
            } catch (DateTimeParseException second) {
                throw new IllegalArgumentException(
                        "The deadline must be an ISO-8601 instant, e.g. 2026-12-31T17:00:00Z.");
            }
        }
        Timestamp deadline = Timestamp.from(instant);
        if (!deadline.after(clock.now())) {
            throw new IllegalArgumentException("The deadline must be in the future.");
        }
        return deadline;
    }

    /**
     * The delivery body. Built here, in the same transaction as the request, so
     * the outbox row and the ask describe exactly the same thing.
     */
    private String buildPayload(String requestUuid, NewsPostEntity post, ModerationAction action,
            String reason, Timestamp deadline, String admin) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("requestUuid", requestUuid);
        payload.put("postUuid", post.getUuid());
        payload.put("postTitle", post.getTitle());
        payload.put("postType", post.getPostType());
        payload.put("posterUsername", post.getAuthorUsername());
        payload.put("action", action.name());
        payload.put("reason", reason);
        payload.put("deadlineAt", deadline.toInstant().toString());
        payload.put("requestedBy", admin);
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            log.warn("Unable to serialise the moderation payload ({}); sending a minimal body",
                    e.getMessage());
            return "{\"postUuid\":\"" + post.getUuid() + "\"}";
        }
    }

    /** Statuses the management page can filter by; everything else is ignored. */
    public static boolean isKnownStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return true;
        }
        for (ModerationStatus status : ModerationStatus.values()) {
            if (status.name().equalsIgnoreCase(raw.trim())) {
                return true;
            }
        }
        return false;
    }
}
