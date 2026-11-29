package com.qrpublic.apartment.news.domain;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Live comment counts of a feed page, read from comment-app's INTERNAL batch
 * endpoint (POST /comment/internal/v1/comments/counts) over a direct
 * server-to-server call — the gateway denies that path to browsers exactly so
 * services can use it between themselves.
 *
 * Keys are comment-app's generic pair: NEWS posts appear as "POST:{uuid}",
 * guidelines as "GUIDELINE:{uuid}". The call is best effort with a short
 * timeout: an unreachable or slow comment service renders 0 comments on the
 * cards, never a failed feed (the counts are decoration, not truth the feed
 * cannot be shown without).
 */
@Slf4j
@Component
public class CommentCountClient {

    /** {targetType, targetId} pair, the shape comment-app's CountKey expects. */
    public record CountKey(String targetType, String targetId) {
    }

    private final WebClient commentClient;

    public CommentCountClient(@Value("${news.comment-service-url:http://127.0.0.1:9091}") String commentServiceUrl) {
        // comment-app serves under its own /comment base path, so the direct
        // URL carries it (the gateway prefix is NOT part of this call).
        this.commentClient = WebClient.builder()
                .baseUrl(commentServiceUrl + "/comment")
                .build();
    }

    /**
     * Counts keyed "{targetType}:{targetId}"; targets without a thread are
     * absent, callers default them to 0. An empty request never calls out.
     */
    public Map<String, Long> counts(List<CountKey> keys) {
        if (keys == null || keys.isEmpty()) {
            return Map.of();
        }
        try {
            Map<String, Long> body = commentClient.post()
                    .uri("/internal/v1/comments/counts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(keys)
                    .retrieve()
                    .bodyToMono(new ParameterizedTypeReference<Map<String, Long>>() {
                    })
                    .timeout(Duration.ofSeconds(2))
                    .onErrorResume(error -> {
                        log.debug("Comment-count lookup failed: {}", error.getMessage());
                        return Mono.empty();
                    })
                    .block(Duration.ofSeconds(3));
            return body == null ? Map.of() : body;
        } catch (Exception e) {
            log.debug("Comment-count lookup unavailable: {}", e.getMessage());
            return Map.of();
        }
    }
}
