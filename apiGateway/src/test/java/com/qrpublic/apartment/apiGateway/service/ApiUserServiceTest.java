package com.qrpublic.apartment.apiGateway.service;

import com.qrpublic.apartment.adapter.authentication.response.FindUserResponse;
import com.qrpublic.apartment.apiGateway.integration.UserClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The one place an account becomes a set of Spring Security authorities, which
 * is
 * what every {@code hasAnyAuthority} check in the gateway then evaluates.
 *
 * <p>
 * Two things here are load-bearing. If only the first role were carried, an
 * account
 * that is SELLER and WRITER would pass the seller routes and be refused the
 * news
 * ones, and nothing in the response would explain why. If a deactivated account
 * still built usable UserDetails, deactivating somebody in the admin screen
 * would be
 * decorative - the column was written for months and never read, which is
 * exactly the
 * bug this closes.
 */
class ApiUserServiceTest {

        private UserClient userClient;
        private ApiUserService service;

        @BeforeEach
        void setUp() {
                userClient = mock(UserClient.class);
                service = new ApiUserService();
                ReflectionTestUtils.setField(service, "userClient", userClient);
        }

        private FindUserResponse account(String primaryRole, List<String> roles, Boolean active) {
                FindUserResponse response = new FindUserResponse();
                response.setUserName("user01");
                response.setEncodedPassword("hash");
                response.setName("User One");
                response.setRole(primaryRole);
                response.setRoles(roles);
                response.setActive(active);
                return response;
        }

        @Test
        void everyRoleOnTheAccountBecomesAnAuthority() {
                when(userClient.findUserByUsername(any()))
                                .thenReturn(Mono.just(account("SELLER", List.of("SELLER", "WRITER"), true)));

                StepVerifier.create(service.findByUsername("user01"))
                                .assertNext(user -> {
                                        assertThat(user.getAuthorities()).extracting(a -> a.getAuthority())
                                                        .containsExactly("SELLER", "WRITER");
                                        assertThat(user.isEnabled()).isTrue();
                                })
                                .verifyComplete();
        }

        /**
         * An account service that has not been upgraded sends no roles list. Falling
         * back
         * to the single legacy value keeps a staged rollout from logging everybody out;
         * treating the absent list as "no roles" would.
         */
        @Test
        void aLegacySingleRoleResponseStillAuthenticates() {
                when(userClient.findUserByUsername(any()))
                                .thenReturn(Mono.just(account("Admin", null, null)));

                StepVerifier.create(service.findByUsername("user01"))
                                .assertNext(user -> {
                                        assertThat(user.getAuthorities()).extracting(a -> a.getAuthority())
                                                        .containsExactly("Admin");
                                        // An unset flag is not a deactivation; every existing reader
                                        // treats it as usable.
                                        assertThat(user.isEnabled()).isTrue();
                                })
                                .verifyComplete();
        }

        @Test
        void aDeactivatedAccountIsBuiltDisabledSoLoginRefusesIt() {
                when(userClient.findUserByUsername(any()))
                                .thenReturn(Mono.just(account("SELLER", List.of("SELLER", "WRITER"), false)));

                StepVerifier.create(service.findByUsername("user01"))
                                .assertNext(user -> assertThat(user.isEnabled()).isFalse())
                                .verifyComplete();
        }

        /**
         * A role-less account would authenticate, get a token with no authorities, and
         * then be answered 401 by every route - signed in and able to do nothing.
         * Failing
         * here turns that into an honest login error.
         */
        @Test
        void anAccountWithNoRolesAtAllCannotAuthenticate() {
                when(userClient.findUserByUsername(any())).thenReturn(Mono.just(account(null, List.of(), true)));

                StepVerifier.create(service.findByUsername("user01"))
                                .expectError(UsernameNotFoundException.class)
                                .verify();
        }

        @Test
        void blankEntriesInTheRoleListAreDroppedRatherThanMadeIntoAuthorities() {
                when(userClient.findUserByUsername(any()))
                                .thenReturn(Mono.just(account("SELLER", List.of("SELLER", " ", "WRITER"), true)));

                StepVerifier.create(service.findByUsername("user01"))
                                .assertNext(user -> assertThat(user.getAuthorities()).extracting(a -> a.getAuthority())
                                                .containsExactly("SELLER", "WRITER"))
                                .verifyComplete();
        }
}
