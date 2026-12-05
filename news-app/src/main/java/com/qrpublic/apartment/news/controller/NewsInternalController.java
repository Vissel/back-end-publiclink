package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.core.service.CoreNewsService;
import com.qrpublic.apartment.news.entity.NewsPostEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Service-to-service surface. The gateway denies {@code /news/internal/**}
 * outright, so only another service on the protected network can reach it.
 *
 * <p>
 * It answers one question for comment-app: is the post behind this thread still
 * live? Without it, a thread on a deleted post would stay readable, writable
 * and
 * downloadable — the comments are stored in a different database and cannot
 * join
 * to the post.
 *
 * <p>
 * The call is authenticated with a per-caller secret rather than a user token,
 * because there is no user. The secret comes from configuration; a missing one
 * fails CLOSED (503) instead of answering an unauthenticated caller. Batches
 * are
 * capped so one caller cannot turn this into a full-table scan, and unknown ids
 * answer {@code UNKNOWN} so a caller can decide its own policy rather than
 * treating "not found" as "live".
 */
@Slf4j
@RestController
@RequestMapping("/internal/v1/targets")
public class NewsInternalController {

    private static final String SERVICE_ID_HEADER = "X-Service-ID";
    private static final String SERVICE_KEY_HEADER = "X-Service-Key";
    private static final int MAX_BATCH = 100;

    @Autowired
    private CoreNewsService coreNewsService;

    @Value("${news.service-key:}")
    private String serviceKey;

    @PostMapping("/status")
    public Mono<ResponseEntity<List<TargetStatus>>> status(
            @RequestHeader(value = SERVICE_ID_HEADER, required = false) String serviceId,
            @RequestHeader(value = SERVICE_KEY_HEADER, required = false) String providedKey,
            @RequestBody(required = false) List<TargetRef> refs) {
        if (!serviceAuthorised(providedKey)) {
            return Mono.just(ResponseEntity.status(403).build());
        }
        if (refs == null || refs.isEmpty()) {
            return Mono.just(ResponseEntity.ok(List.of()));
        }
        if (refs.size() > MAX_BATCH) {
            return Mono.just(ResponseEntity.badRequest().build());
        }
        return Mono.fromCallable(() -> {
            List<TargetStatus> statuses = new ArrayList<>(refs.size());
            for (TargetRef ref : refs) {
                statuses.add(resolve(ref));
            }
            return ResponseEntity.ok(statuses);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private TargetStatus resolve(TargetRef ref) {
        if (ref == null || ref.targetId() == null || ref.targetId().isBlank()) {
            return new TargetStatus(null, null, "UNKNOWN");
        }
        String type = ref.targetType() == null ? "" : ref.targetType().trim().toUpperCase();
        if (!"POST".equals(type) && !"GUIDELINE".equals(type)) {
            return new TargetStatus(ref.targetType(), ref.targetId(), "UNKNOWN");
        }
        Optional<NewsPostEntity> post = coreNewsService.findPostByUuid(ref.targetId().trim());
        if (post.isEmpty()) {
            return new TargetStatus(type, ref.targetId(), "UNKNOWN");
        }
        // A post whose declared type does not match the thread's type is not the
        // target the caller thinks it is; refuse rather than leak another thread.
        boolean typeMatches = "GUIDELINE".equals(post.get().getPostType())
                ? "GUIDELINE".equals(type)
                : "POST".equals(type);
        if (!typeMatches) {
            return new TargetStatus(type, ref.targetId(), "UNKNOWN");
        }
        return new TargetStatus(type, ref.targetId(), post.get().isDeleted() ? "DELETED" : "LIVE");
    }

    private boolean serviceAuthorised(String providedKey) {
        if (serviceKey == null || serviceKey.isBlank()) {
            log.warn("Rejecting internal call: news.service-key is not configured");
            return false;
        }
        if (providedKey == null || providedKey.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(serviceKey.getBytes(StandardCharsets.UTF_8),
                providedKey.getBytes(StandardCharsets.UTF_8));
    }

    /** One thread target the caller cares about. */
    public record TargetRef(String targetType, String targetId) {
    }

    /** LIVE / DELETED / UNKNOWN. */
    public record TargetStatus(String targetType, String targetId, String status) {
    }
}
