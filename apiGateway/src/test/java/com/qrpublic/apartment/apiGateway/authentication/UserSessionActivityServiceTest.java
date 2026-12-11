package com.qrpublic.apartment.apiGateway.authentication;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The idle clock itself: which roles are exempt, and how a marker's presence,
 * age and readability map onto "session expired".
 */
class UserSessionActivityServiceTest {

    private static final String USERNAME = "user01";
    private static final String ACTIVITY_KEY = "user_activity:" + USERNAME;
    private static final long IDLE_EXPIRATION_MS = 60_000L;

    private ReactiveStringRedisTemplate redisTemplate;
    private ReactiveValueOperations<String, String> valueOps;
    private UserSessionActivityService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(ReactiveStringRedisTemplate.class);
        valueOps = mock(ReactiveValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        service = new UserSessionActivityService();
        ReflectionTestUtils.setField(service, "redisTemplate", redisTemplate);
        ReflectionTestUtils.setField(service, "idleExpiration", IDLE_EXPIRATION_MS);
    }

    @Test
    void adminRolesAreExemptAndNothingElseIs() {
        assertThat(UserSessionActivityService.isAdminUser(List.of("Admin"))).isTrue();
        assertThat(UserSessionActivityService.isAdminUser(List.of("Badminton_Admin"))).isTrue();
        assertThat(UserSessionActivityService.isAdminUser(List.of("SELLER", "Admin"))).isTrue();
        assertThat(UserSessionActivityService.isAdminUser(List.of("ROLE_ADMIN"))).isTrue();
        assertThat(UserSessionActivityService.isAdminUser(List.of("SELLER", "WRITER"))).isFalse();
        assertThat(UserSessionActivityService.isAdminUser(List.of("BUYER"))).isFalse();
        assertThat(UserSessionActivityService.isAdminUser(List.of())).isFalse();
        assertThat(UserSessionActivityService.isAdminUser(null)).isFalse();
    }

    @Test
    void touchWritesAMarkerWithTheIdleWindowTtl() {
        when(valueOps.set(eq(ACTIVITY_KEY), anyString(), eq(Duration.ofMillis(IDLE_EXPIRATION_MS))))
                .thenReturn(Mono.just(true));

        StepVerifier.create(service.touch(USERNAME))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    void aMissingMarkerMeansTheSessionIsIdleExpired() {
        when(valueOps.get(ACTIVITY_KEY)).thenReturn(Mono.empty());

        StepVerifier.create(service.isIdleExpired(USERNAME))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    void aRecentMarkerKeepsTheSessionAlive() {
        when(valueOps.get(ACTIVITY_KEY))
                .thenReturn(Mono.just(String.valueOf(System.currentTimeMillis() - 1_000)));

        StepVerifier.create(service.isIdleExpired(USERNAME))
                .expectNext(false)
                .verifyComplete();
    }

    @Test
    void aStaleMarkerExpiresTheSession() {
        when(valueOps.get(ACTIVITY_KEY))
                .thenReturn(Mono.just(String.valueOf(System.currentTimeMillis() - 120_000)));

        StepVerifier.create(service.isIdleExpired(USERNAME))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    void anUnreadableMarkerIsTreatedAsExpired() {
        when(valueOps.get(ACTIVITY_KEY)).thenReturn(Mono.just("not-a-timestamp"));

        StepVerifier.create(service.isIdleExpired(USERNAME))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    void aRedisErrorFailsOpenSoAnOutageDoesNotLogEveryoneOutHere() {
        when(valueOps.get(ACTIVITY_KEY)).thenReturn(Mono.error(new RuntimeException("redis down")));

        StepVerifier.create(service.isIdleExpired(USERNAME))
                .expectNext(false)
                .verifyComplete();
    }

    @Test
    void touchSwallowsRedisErrorsSoRequestsStillProceed() {
        when(valueOps.set(eq(ACTIVITY_KEY), anyString(), eq(Duration.ofMillis(IDLE_EXPIRATION_MS))))
                .thenReturn(Mono.error(new RuntimeException("redis down")));

        StepVerifier.create(service.touch(USERNAME))
                .expectNext(false)
                .verifyComplete();
    }

    @Test
    void clearDeletesTheMarker() {
        when(redisTemplate.delete(ACTIVITY_KEY)).thenReturn(Mono.just(1L));

        StepVerifier.create(service.clear(USERNAME))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    void clearOfAnAbsentMarkerReportsFalseWithoutFailing() {
        when(redisTemplate.delete(ACTIVITY_KEY)).thenReturn(Mono.just(0L));

        StepVerifier.create(service.clear(USERNAME))
                .expectNext(false)
                .verifyComplete();
    }
}
