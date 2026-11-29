package com.qrpublic.apartment.news.domain;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * Resolves the human display name snapshot written onto a new post.
 *
 * Deliberately best effort, exactly like comment-app's AuthorProfileDomain:
 * the authoritative identity is the username the gateway forwards in
 * X-User-ID, and a slow or down profile service must never stop a post from
 * being created, so every lookup has a short timeout and a fallback:
 * publiclink-app /api/v1/account/self (the business row
 * publiclink-db.user.name,
 * the single display-name source of this application), falling back to the
 * user service's full_name, then the username. Admins have no business row,
 * which is why the fallback exists.
 *
 * Avatars are NOT handled here: the frontend renders post authors through
 * comment-app's public avatar endpoint, so one cache serves every social
 * surface of the product.
 *
 * Called from the service layer's bounded-elastic workers, never from the
 * event loop, so the bounded blocks below are safe.
 */
@Slf4j
@Component
public class AuthorProfileDomain {

    private static final String USER_ID_HEADER = "X-User-ID";

    private final WebClient publiclinkClient;
    private final WebClient userClient;

    public AuthorProfileDomain(
            @Value("${news.publiclink-service-url:http://127.0.0.1:9080}") String publiclinkServiceUrl,
            @Value("${news.user-service-url:http://127.0.0.1:8082}") String userServiceUrl) {
        this.publiclinkClient = WebClient.builder().baseUrl(publiclinkServiceUrl).build();
        this.userClient = WebClient.builder().baseUrl(userServiceUrl).build();
    }

    /** Display name for the snapshot; never null (falls back to username). */
    public String resolveDisplayName(String username) {
        return firstNonBlank(fetchBusinessName(username), fetchUserFullName(username), username);
    }

    private Optional<String> fetchBusinessName(String username) {
        try {
            Envelope<SelfProfile> body = publiclinkClient.get()
                    .uri("/api/v1/account/self")
                    .header(USER_ID_HEADER, username)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .bodyToMono(new org.springframework.core.ParameterizedTypeReference<Envelope<SelfProfile>>() {
                    })
                    .timeout(Duration.ofSeconds(3))
                    .onErrorResume(error -> {
                        log.debug("Business-name lookup failed for {}: {}", username, error.getMessage());
                        return Mono.empty();
                    })
                    .block(Duration.ofSeconds(4));
            return Optional.ofNullable(body == null || body.data == null ? null : blankToNull(body.data.name));
        } catch (Exception e) {
            log.debug("Business-name lookup unavailable for {}: {}", username, e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<String> fetchUserFullName(String username) {
        try {
            Envelope<FoundUser> body = userClient.post()
                    .uri("/api/v1/user/findByUsername")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("userName", username))
                    .retrieve()
                    .bodyToMono(new org.springframework.core.ParameterizedTypeReference<Envelope<FoundUser>>() {
                    })
                    .timeout(Duration.ofSeconds(3))
                    .onErrorResume(error -> {
                        log.debug("User-service name lookup failed for {}: {}", username, error.getMessage());
                        return Mono.empty();
                    })
                    .block(Duration.ofSeconds(4));
            return Optional.ofNullable(body == null || body.data == null ? null : blankToNull(body.data.name));
        } catch (Exception e) {
            log.debug("User-service name lookup unavailable for {}: {}", username, e.getMessage());
            return Optional.empty();
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String firstNonBlank(Optional<String> first, Optional<String> second, String fallback) {
        return first.map(String::trim)
                .or(() -> second.map(String::trim))
                .filter(value -> !value.isEmpty())
                .orElse(fallback);
    }

    /** Shape of the {success, data, ...} envelope both upstream services use. */
    private static class Envelope<T> {
        public boolean success;
        public T data;
    }

    /** Subset of publiclink-app's SelfProfileResponse (the business row's name). */
    private static class SelfProfile {
        public String name;
    }

    /** Subset of the user service's FindUserResponse. */
    private static class FoundUser {
        public String userName;
        public String name;
    }
}
