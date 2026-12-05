package com.qrpublic.apartment.integration;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;

/** Best-effort server-to-server delivery of booking updates to chat-app. */
@Slf4j
@Component
public class ChatMessageClient {
    private final WebClient webClient;

    public ChatMessageClient(@Value("${chat.service.url:http://localhost:9090}") String chatServiceUrl) {
        this.webClient = WebClient.builder().baseUrl(chatServiceUrl).build();
    }

    public Mono<Void> sendSystemMessage(String ownerUsername, String content) {
        if (ownerUsername == null || ownerUsername.isBlank() || content == null || content.isBlank()) {
            return Mono.empty();
        }
        return webClient.post()
                .uri("/chat/internal/v1/chat/system-message")
                .bodyValue(new SystemMessageRequest(ownerUsername, content))
                .retrieve()
                .bodyToMono(Void.class)
                .timeout(Duration.ofSeconds(3))
                .onErrorResume(error -> {
                    log.warn("Chat system-message delivery failed for [{}]: {}", ownerUsername, error.getMessage());
                    return Mono.empty();
                });
    }

    /** Exact chat-app request body. */
    public record SystemMessageRequest(String ownerUsername, String content, String sourceEventId) {

        /** Best-effort callers keep their two-argument shape (no dedupe key). */
        public SystemMessageRequest(String ownerUsername, String content) {
            this(ownerUsername, content, null);
        }
    }

    /**
     * Same call, but the caller needs to know whether it worked.
     *
     * <p>
     * The best-effort variant above swallows a failure, which is right for a
     * booking update nobody is waiting on. A moderation delivery is different:
     * the admin management page reports which channels actually landed, and
     * news-app's outbox retries on failure, so an error has to travel back
     * instead of being logged and forgotten.
     */
    public Mono<Void> sendSystemMessageStrict(String ownerUsername, String content) {
        return sendSystemMessageStrict(ownerUsername, content, null);
    }

    /**
     * The same strict call with a durable idempotency key: chat-app returns the
     * message created the first time instead of appending a duplicate when this
     * caller retries after an ambiguous failure.
     */
    public Mono<Void> sendSystemMessageStrict(String ownerUsername, String content, String sourceEventId) {
        if (ownerUsername == null || ownerUsername.isBlank() || content == null || content.isBlank()) {
            return Mono.error(new IllegalArgumentException("ownerUsername and content are required."));
        }
        return webClient.post()
                .uri("/chat/internal/v1/chat/system-message")
                .bodyValue(new SystemMessageRequest(ownerUsername, content, sourceEventId))
                .retrieve()
                .bodyToMono(Void.class)
                .timeout(Duration.ofSeconds(4));
    }
}
