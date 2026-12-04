package com.qrpublic.apartment.news.domain;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Resolves full names for new post snapshots and existing post views.
 *
 * Deliberately best effort, exactly like comment-app's AuthorProfileDomain:
 * the authoritative identity is the username the gateway forwards in
 * X-User-ID, and a slow or down profile service must never stop a post from
 * being created, so every lookup has a short timeout and a fallback:
 * publiclink-app /publiclink/api/v1/account/self (the business row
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

    // Bound both retention and retry frequency on the public feed. Failed name
    // lookups expire quickly so a temporary outage never freezes a login as a name.
    private final Map<String, CachedName> names = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CachedName> eldest) {
            return size() > 1024;
        }
    });

    private record CachedName(String value, long expiresAt) {
    }

    public AuthorProfileDomain(
            @Value("${news.publiclink-service-url:http://127.0.0.1:9080}") String publiclinkServiceUrl,
            @Value("${news.user-service-url:http://127.0.0.1:8082}") String userServiceUrl) {
        this.publiclinkClient = WebClient.builder().baseUrl(publiclinkServiceUrl).build();
        this.userClient = WebClient.builder().baseUrl(userServiceUrl).build();
    }

    /**
     * Full name, falling back to the username when the profile cannot be resolved.
     */
    public String resolveDisplayName(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        CachedName cached = names.get(username);
        if (cached != null && cached.expiresAt() > System.currentTimeMillis()) {
            return cached.value();
        }
        String name = fetchBusinessName(username)
                .filter(value -> !value.equals(username))
                .or(() -> fetchUserFullName(username))
                .orElse(username);
        long ttl = name.equals(username) ? 30_000 : 300_000;
        names.put(username, new CachedName(name, System.currentTimeMillis() + ttl));
        return name;
    }

    /**
     * One lookup per distinct author, bounded in parallel; never called on the
     * event loop.
     */
    public Map<String, String> resolveDisplayNames(Collection<String> usernames) {
        return Flux
                .fromIterable(usernames.stream().filter(username -> username != null && !username.isBlank()).toList())
                .distinct()
                .flatMap(username -> Mono.fromCallable(() -> Map.entry(username, resolveDisplayName(username)))
                        .subscribeOn(Schedulers.boundedElastic()), 8)
                .collectMap(Map.Entry::getKey, Map.Entry::getValue)
                .block();
    }

    private Optional<String> fetchBusinessName(String username) {
        try {
            SelfProfile body = publiclinkClient.get()
                    .uri("/publiclink/api/v1/account/self")
                    .header(USER_ID_HEADER, username)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .bodyToMono(SelfProfile.class)
                    .timeout(Duration.ofSeconds(3))
                    .onErrorResume(error -> {
                        log.debug("Business-name lookup failed for {}: {}", username, error.getMessage());
                        return Mono.empty();
                    })
                    .block(Duration.ofSeconds(4));
            return Optional.ofNullable(body == null ? null : blankToNull(body.name));
        } catch (Exception e) {
            log.debug("Business-name lookup unavailable for {}: {}", username, e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<String> fetchUserFullName(String username) {
        try {
            FoundUser body = userClient.post()
                    .uri("/api/v1/user/findByUsername")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("userName", username))
                    .retrieve()
                    .bodyToMono(FoundUser.class)
                    .timeout(Duration.ofSeconds(3))
                    .onErrorResume(error -> {
                        log.debug("User-service name lookup failed for {}: {}", username, error.getMessage());
                        return Mono.empty();
                    })
                    .block(Duration.ofSeconds(4));
            return Optional.ofNullable(body == null ? null : blankToNull(body.name));
        } catch (Exception e) {
            log.debug("User-service name lookup unavailable for {}: {}", username, e.getMessage());
            return Optional.empty();
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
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
