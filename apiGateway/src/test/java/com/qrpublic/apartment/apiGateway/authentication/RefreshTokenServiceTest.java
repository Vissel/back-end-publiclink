package com.qrpublic.apartment.apiGateway.authentication;

import com.qrpublic.apartment.adapter.authentication.response.FindUserResponse;
import com.qrpublic.apartment.apiGateway.authentication.request.RefreshTokenRequest;
import com.qrpublic.apartment.apiGateway.exception.BusinessException;
import com.qrpublic.apartment.apiGateway.exception.ErrorCode;
import com.qrpublic.apartment.apiGateway.integration.UserClient;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Token rotation, which is where a role change or a deactivation actually
 * lands.
 *
 * <p>
 * The access token is stateless, so nothing can shorten the window in which an
 * already-issued token keeps working. What CAN be guaranteed is that the next
 * token
 * is not minted with stale answers: a refresh re-reads the account, so a WRITER
 * role revoked ten minutes ago must not be handed back for another hour, and an
 * account an admin deactivated must not get a fresh session at all.
 */
class RefreshTokenServiceTest {

        private static final String TOKEN = "refresh-token";
        private static final String USERNAME = "user01";

        private JwtTokenProducer jwtTokenProducer;
        private RefreshTokenStorageService storageService;
        private Validator validator;
        private UserClient userClient;
        private UserSessionActivityService sessionActivityService;
        private RefreshTokenService service;

        @BeforeEach
        void setUp() {
                jwtTokenProducer = mock(JwtTokenProducer.class);
                storageService = mock(RefreshTokenStorageService.class);
                validator = mock(Validator.class);
                userClient = mock(UserClient.class);
                sessionActivityService = mock(UserSessionActivityService.class);

                service = new RefreshTokenService();
                ReflectionTestUtils.setField(service, "jwtTokenProducer", jwtTokenProducer);
                ReflectionTestUtils.setField(service, "storageService", storageService);
                ReflectionTestUtils.setField(service, "validator", validator);
                ReflectionTestUtils.setField(service, "userClient", userClient);
                ReflectionTestUtils.setField(service, "sessionActivityService", sessionActivityService);
                ReflectionTestUtils.setField(service, "accessExpiration", 3_600_000L);
                ReflectionTestUtils.setField(service, "refreshExpiration", 86_400_000L);

                // The steps before the one under test: a live, unblacklisted, correctly
                // owned token whose old row rotated out cleanly.
                lenient().when(validator.validate(any())).thenReturn(Set.of());
                lenient().when(jwtTokenProducer.validateRefreshToken(TOKEN)).thenReturn(Mono.just(true));
                lenient().when(storageService.isTokenBlacklisted(TOKEN)).thenReturn(Mono.just(false));
                lenient().when(jwtTokenProducer.extractUsernameFromRefreshToken(TOKEN)).thenReturn(Mono.just(USERNAME));
                lenient().when(storageService.validateAndGetRefreshToken(TOKEN))
                                .thenReturn(Mono.just(new RefreshTokenStorageService.TokenData(USERNAME, "SELLER")));
                lenient().when(storageService.deleteRefreshToken(TOKEN)).thenReturn(Mono.just(true));
                lenient().when(jwtTokenProducer.generateToken(anyString(), anyList(), any()))
                                .thenReturn("new-access-token");
                lenient().when(jwtTokenProducer.generateRefreshToken(anyString())).thenReturn("new-refresh-token");
                lenient().when(storageService.storeRefreshToken(anyString(), anyString(), anyString(), anyLong()))
                                .thenReturn(Mono.just(true));
                // Defaults for the tests whose subject is not the idle clock: the
                // session is active and activity writes succeed.
                lenient().when(sessionActivityService.isIdleExpired(anyString())).thenReturn(Mono.just(false));
                lenient().when(sessionActivityService.touch(anyString())).thenReturn(Mono.just(true));
                lenient().when(sessionActivityService.clear(anyString())).thenReturn(Mono.just(true));
        }

        private FindUserResponse account(List<String> roles, String legacyRole, Boolean active) {
                FindUserResponse response = new FindUserResponse();
                response.setUserName(USERNAME);
                response.setRole(legacyRole);
                response.setRoles(roles);
                response.setActive(active);
                response.setName("User One");
                return response;
        }

        private RefreshTokenRequest request() {
                RefreshTokenRequest request = new RefreshTokenRequest();
                request.setRefreshToken(TOKEN);
                return request;
        }

        /**
         * The deactivation is the only thing that makes the admin screen's Deactivate
         * button mean anything on an existing session, so it has to be enforced here.
         */
        @Test
        void aDeactivatedAccountIsRefusedANewSession() {
                when(userClient.findUserByUsername(any()))
                                .thenReturn(Mono.just(account(List.of("SELLER", "WRITER"), "SELLER", false)));

                StepVerifier.create(service.refreshAccessToken(request()))
                                .expectErrorSatisfies(error -> assertThat(error)
                                                .isInstanceOf(BusinessException.class)
                                                .extracting(e -> ((BusinessException) e).getErrorCode())
                                                .isEqualTo(ErrorCode.ACCOUNT_DISABLED))
                                .verify();

                verify(jwtTokenProducer, never()).generateToken(anyString(), anyList(), any());
        }

        /**
         * A refresh is the moment a granted WRITER reaches the browser without a
         * logout,
         * and equally the moment a revoked one disappears.
         */
        @Test
        void theNewAccessTokenCarriesEveryCurrentRole() {
                when(userClient.findUserByUsername(any()))
                                .thenReturn(Mono.just(account(List.of("SELLER", "WRITER"), "SELLER", true)));

                StepVerifier.create(service.refreshAccessToken(request()))
                                .assertNext(response -> assertThat(response.getRoles()).containsExactly("SELLER",
                                                "WRITER"))
                                .verifyComplete();

                ArgumentCaptor<List<String>> minted = ArgumentCaptor.forClass(List.class);
                verify(jwtTokenProducer).generateToken(eq(USERNAME), minted.capture(), any());
                assertThat(minted.getValue()).containsExactly("SELLER", "WRITER");
        }

        /**
         * An account service that predates multi-role answers with one role and no
         * list.
         * Falling back to the cached roles would silently keep a revoked capability
         * alive.
         */
        @Test
        void aLegacyResponseWithoutARoleListStillRotatesWithItsRole() {
                when(userClient.findUserByUsername(any()))
                                .thenReturn(Mono.just(account(null, "Admin", true)));

                StepVerifier.create(service.refreshAccessToken(request()))
                                .assertNext(response -> assertThat(response.getRoles()).containsExactly("Admin"))
                                .verifyComplete();
        }

        /**
         * The roles cached in Redis at login are the fallback of last resort, not the
         * answer. Here the account service reported nothing at all, so a rotation must
         * keep the session alive on the cached set rather than mint an empty one.
         */
        @Test
        void cachedRolesAreOnlyTheFallbackWhenTheAccountServiceReportsNothing() {
                when(userClient.findUserByUsername(any())).thenReturn(Mono.empty());

                StepVerifier.create(service.refreshAccessToken(request()))
                                .assertNext(response -> assertThat(response.getRoles()).containsExactly("SELLER"))
                                .verifyComplete();
        }

        /**
         * The idle timeout is what actually ends a session that keeps rotating
         * forever otherwise: once the marker has died, the refresh must not mint a
         * new pair. The terminal 401 is what makes the SPA call /logout and sign
         * out.
         */
        @Test
        void anIdleExpiredSessionIsRefusedWithSessionExpired() {
                when(userClient.findUserByUsername(any()))
                                .thenReturn(Mono.just(account(List.of("SELLER"), "SELLER", true)));
                when(sessionActivityService.isIdleExpired(USERNAME)).thenReturn(Mono.just(true));

                StepVerifier.create(service.refreshAccessToken(request()))
                                .expectErrorSatisfies(error -> assertThat(error)
                                                .isInstanceOf(BusinessException.class)
                                                .extracting(e -> ((BusinessException) e).getErrorCode())
                                                .isEqualTo(ErrorCode.SESSION_EXPIRED))
                                .verify();

                verify(sessionActivityService).clear(USERNAME);
                verify(jwtTokenProducer, never()).generateToken(anyString(), anyList(), any());
                verify(storageService, never()).storeRefreshToken(anyString(), anyString(), anyString(), anyLong());
        }

        /**
         * Admins are exempt: their refresh path must not even consult the idle
         * clock, and must not write an activity marker.
         */
        @Test
        void adminRefreshSkipsTheIdleClockEntirely() {
                when(userClient.findUserByUsername(any()))
                                .thenReturn(Mono.just(account(List.of("Admin"), "Admin", true)));

                StepVerifier.create(service.refreshAccessToken(request()))
                                .assertNext(response -> assertThat(response.getUsername()).isEqualTo(USERNAME))
                                .verifyComplete();

                verify(sessionActivityService, never()).isIdleExpired(anyString());
                verify(sessionActivityService, never()).touch(anyString());
        }

        /**
         * A refresh is an interaction: a live non-admin session gets its marker
         * renewed as part of the rotation.
         */
        @Test
        void aLiveRefreshRenewsTheIdleMarker() {
                when(userClient.findUserByUsername(any()))
                                .thenReturn(Mono.just(account(List.of("SELLER"), "SELLER", true)));

                StepVerifier.create(service.refreshAccessToken(request()))
                                .assertNext(response -> assertThat(response.getRefreshToken())
                                                .isEqualTo("new-refresh-token"))
                                .verifyComplete();

                verify(sessionActivityService).touch(USERNAME);
        }
}
