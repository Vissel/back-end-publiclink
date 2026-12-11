package com.qrpublic.apartment.apiGateway.authentication;

import com.qrpublic.apartment.adapter.security.Role;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Collection;

/**
 * Sliding idle-timeout bookkeeping for signed-in sessions.
 *
 * <p>
 * The access JWT is stateless and the refresh token is rotated every time, so
 * without this service a session that is touched once per day would never end.
 * Every authenticated request for a non-admin user writes a
 * {@code user_activity:<username>} marker whose Redis TTL is the idle window
 * ({@code session.idle-expiration}); once the marker dies, both the request
 * filter and the refresh flow treat the session as expired. Admins are exempt:
 * their sessions keep the previous "always alive while the refresh token
 * rotates" behaviour.
 *
 * <p>
 * The clock is per username, not per device: any active tab of an account
 * keeps every other tab of that account alive. The marker is therefore a
 * sliding window on "has this user touched the system recently", which is the
 * requirement - not a per-browser-session timer.
 */
@Slf4j
@Service
public class UserSessionActivityService {

    private static final String ACTIVITY_PREFIX = "user_activity:";

    @Autowired
    private ReactiveStringRedisTemplate redisTemplate;

    @Value("${session.idle-expiration}")
    private long idleExpiration;

    /**
     * Whether the role set is exempt from the idle timeout. Matches the gateway's
     * own admin definition: {@code Admin} and {@code Badminton_Admin}.
     */
    public static boolean isAdminUser(Collection<String> roles) {
        return Role.grantsAny(roles, Role.ADMIN, Role.BADMINTON_ADMIN);
    }

    /**
     * Record activity now: (re)writes the marker with a fresh idle-window TTL.
     *
     * @return true when the write succeeded; failures degrade to false rather
     *         than an error so one Redis hiccup never breaks a request
     */
    public Mono<Boolean> touch(String username) {
        String key = ACTIVITY_PREFIX + username;

        return redisTemplate.opsForValue()
                .set(key, String.valueOf(System.currentTimeMillis()), Duration.ofMillis(idleExpiration))
                .doOnSuccess(success -> {
                    if (!success) {
                        log.warn("Failed to record session activity for user: {}", username);
                    }
                })
                .onErrorResume(e -> {
                    log.error("Redis error recording session activity for user: {} | Error: {}", username,
                            e.getMessage());
                    return Mono.just(false);
                });
    }

    /**
     * Whether the user has been idle longer than the window.
     *
     * <p>
     * A missing marker means the session predates activity tracking or its
     * marker already expired - either way the session cannot prove recent
     * interaction, so it is treated as expired (fail closed). A Redis error is
     * the only fail-open case: the refresh flow validates against Redis anyway,
     * so an outage would end the session there without this check piling on.
     *
     * @return true when the session should be treated as idle-expired
     */
    public Mono<Boolean> isIdleExpired(String username) {
        String key = ACTIVITY_PREFIX + username;

        return redisTemplate.opsForValue()
                .get(key)
                .map(value -> {
                    try {
                        long lastActivity = Long.parseLong(value);
                        return System.currentTimeMillis() - lastActivity > idleExpiration;
                    } catch (NumberFormatException e) {
                        log.warn("Unreadable session activity marker for user: {} | Value: {}", username, value);
                        return true;
                    }
                })
                .defaultIfEmpty(true)
                .onErrorResume(e -> {
                    log.error("Redis error reading session activity for user: {} | Error: {}", username,
                            e.getMessage());
                    return Mono.just(false);
                });
    }

    /**
     * Drop the marker (logout / expiry cleanup) so a future login starts clean.
     */
    public Mono<Boolean> clear(String username) {
        String key = ACTIVITY_PREFIX + username;

        return redisTemplate.delete(key)
                .map(deleted -> deleted > 0)
                .onErrorResume(e -> {
                    log.error("Redis error clearing session activity for user: {} | Error: {}", username,
                            e.getMessage());
                    return Mono.just(false);
                });
    }
}
