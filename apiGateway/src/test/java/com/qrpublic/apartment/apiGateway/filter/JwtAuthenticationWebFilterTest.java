package com.qrpublic.apartment.apiGateway.filter;

import com.qrpublic.apartment.apiGateway.authentication.JwtTokenProducer;
import com.qrpublic.apartment.apiGateway.authentication.UserSessionActivityService;
import com.qrpublic.apartment.apiGateway.constant.FilterConstant;
import com.qrpublic.apartment.apiGateway.gatewayConfig.SecurityConfig;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.WebFilterChainProxy;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.mock.http.server.reactive.MockServerHttpRequest.get;

/**
 * Regression tests for the empty-200 catalog bug: a downstream failure used to
 * be swallowed by the trailing onErrorResume around chain.filter, which
 * re-entered
 * the already-routed exchange and answered 200 with no body. The filter must
 * now
 * run the chain exactly once and let downstream errors propagate untouched.
 */
class JwtAuthenticationWebFilterTest {

        private JwtTokenProducer jwtTokenProducer;
        private UserSessionActivityService sessionActivityService;
        private JwtAuthenticationWebFilter filter;
        private WebFilterChain chain;

        @BeforeEach
        void setUp() {
                jwtTokenProducer = mock(JwtTokenProducer.class);
                filter = new JwtAuthenticationWebFilter();
                ReflectionTestUtils.setField(filter, "jwtTokenProducer", jwtTokenProducer);
                sessionActivityService = mock(UserSessionActivityService.class);
                ReflectionTestUtils.setField(filter, "sessionActivityService", sessionActivityService);
                // Defaults for the many tests whose subject is not the idle clock:
                // every non-admin session is active and activity writes succeed.
                lenient().when(sessionActivityService.isIdleExpired(anyString())).thenReturn(Mono.just(false));
                lenient().when(sessionActivityService.touch(anyString())).thenReturn(Mono.just(true));
                chain = mock(WebFilterChain.class);
                when(chain.filter(any())).thenReturn(Mono.empty());
        }

        private Claims stubValidAccessToken(String token, String username, List<String> roles) {
                Claims claims = mock(Claims.class);
                when(jwtTokenProducer.isTokenValid(token)).thenReturn(true);
                when(jwtTokenProducer.getUsernameFromToken(token)).thenReturn(Mono.just(username));
                when(jwtTokenProducer.extractClaims(token)).thenReturn(claims);
                when(claims.get(FilterConstant.TOKEN_TYPE_CLAIM, String.class))
                                .thenReturn(FilterConstant.ACCESS_TOKEN_TYPE);
                when(claims.get(FilterConstant.ROLES_CLAIM)).thenReturn(roles);
                return claims;
        }

        @Test
        void downstreamErrorPropagatesAndChainIsInvokedExactlyOnce() {
                // The bug: the old onErrorResume caught this error and called
                // chain.filter a second time on the already-routed exchange, producing
                // an empty HTTP 200 instead of a real failure.
                when(chain.filter(any())).thenReturn(Mono.error(new IllegalStateException("downstream is down")));
                MockServerWebExchange exchange = MockServerWebExchange
                                .from(get("/publiclink/admin/v1/paymentPlan/catalog")
                                                .header("Authorization", "Bearer good-token"));
                when(jwtTokenProducer.isTokenValid("good-token")).thenReturn(true);
                when(jwtTokenProducer.getUsernameFromToken("good-token"))
                                .thenReturn(Mono.error(new RuntimeException("boom")));

                StepVerifier.create(filter.filter(exchange, chain))
                                .verifyErrorMessage("downstream is down");

                verify(chain, times(1)).filter(any());
        }

        @Test
        void downstreamErrorOnAnonymousRequestIsNotSwallowed() {
                when(chain.filter(any())).thenReturn(Mono.error(new IllegalStateException("no route")));
                MockServerWebExchange exchange = MockServerWebExchange.from(get("/publiclink/api/v1/publish/plans"));

                StepVerifier.create(filter.filter(exchange, chain))
                                .verifyErrorMessage("no route");

                verify(chain, times(1)).filter(any());
        }

        @Test
        void validAccessTokenForwardsIdentityOnceWithSecurityContext() {
                stubValidAccessToken("good-token", "admin", List.of("Admin"));
                MockServerWebExchange exchange = MockServerWebExchange
                                .from(get("/publiclink/admin/v1/paymentPlan/catalog")
                                                .header("Authorization", "Bearer good-token"));

                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                AtomicReference<SecurityContext> securityContextSeen = new AtomicReference<>();
                // Read the security context the way downstream code does: through the
                // subscriber context written by ReactiveSecurityContextHolder.
                when(chain.filter(any())).thenReturn(ReactiveSecurityContextHolder.getContext()
                                .doOnNext(securityContextSeen::set)
                                .onErrorResume(e -> Mono.empty())
                                .then());
                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                assertThat(securityContextSeen.get()).isNotNull();
                assertThat(securityContextSeen.get().getAuthentication().getName()).isEqualTo("admin");
                verify(chain, times(1)).filter(captor.capture());
                ServerWebExchange forwarded = captor.getValue();
                assertThat(forwarded.getRequest().getHeaders().getFirst(FilterConstant.USER_ID_HEADER))
                                .isEqualTo("admin");
                assertThat(forwarded.getRequest().getHeaders().containsKey(FilterConstant.TRACE_ID_HEADER)).isTrue();
                assertThat(forwarded.getRequest().getHeaders().containsKey(FilterConstant.AUTH_TIMESTAMP_HEADER))
                                .isTrue();
        }

        @Test
        void spoofedIdentityHeadersAreStrippedForAnonymousRequests() {
                MockServerWebExchange exchange = MockServerWebExchange.from(get("/publiclink/api/v1/publish/plans")
                                .header(FilterConstant.USER_ID_HEADER, "hacker"));

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                verify(chain, times(1)).filter(captor.capture());
                assertThat(captor.getValue().getRequest().getHeaders().getFirst(FilterConstant.USER_ID_HEADER))
                                .isNull();
        }

        @Test
        void adminTokenSkipsIdleEnforcementEntirely() {
                stubValidAccessToken("admin-token", "admin", List.of("Admin"));
                MockServerWebExchange exchange = MockServerWebExchange
                                .from(get("/publiclink/admin/v1/paymentPlan/catalog")
                                                .header("Authorization", "Bearer admin-token"));

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                verify(chain, times(1)).filter(any());
                verifyNoInteractions(sessionActivityService);
        }

        @Test
        void idleExpiredSellerContinuesAnonymouslyWithoutRenewingTheMarker() {
                stubValidAccessToken("stale-token", "user01", List.of("SELLER"));
                when(sessionActivityService.isIdleExpired("user01")).thenReturn(Mono.just(true));
                MockServerWebExchange exchange = MockServerWebExchange
                                .from(get("/publiclink/admin/v1/paymentPlan/catalog")
                                                .header("Authorization", "Bearer stale-token"));

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                verify(chain, times(1)).filter(captor.capture());
                assertThat(captor.getValue().getRequest().getHeaders().getFirst(FilterConstant.USER_ID_HEADER))
                                .isNull();
                verify(sessionActivityService, never()).touch(anyString());
        }

        @Test
        void activeSellerRenewsTheIdleMarkerAndAuthenticates() {
                stubValidAccessToken("fresh-token", "user01", List.of("SELLER"));
                MockServerWebExchange exchange = MockServerWebExchange
                                .from(get("/publiclink/admin/v1/paymentPlan/catalog")
                                                .header("Authorization", "Bearer fresh-token"));
                AtomicReference<SecurityContext> securityContextSeen = new AtomicReference<>();
                when(chain.filter(any())).thenReturn(ReactiveSecurityContextHolder.getContext()
                                .doOnNext(securityContextSeen::set)
                                .onErrorResume(e -> Mono.empty())
                                .then());

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                verify(sessionActivityService).touch("user01");
                assertThat(securityContextSeen.get()).isNotNull();
                assertThat(securityContextSeen.get().getAuthentication().getName()).isEqualTo("user01");
        }

        @Test
        void idleExpiredYogaCredentialsGet401WithoutTouchingTheMarker() {
                stubValidAccessToken("stale-token", "buyer01", List.of("SELLER"));
                when(sessionActivityService.isIdleExpired("buyer01")).thenReturn(Mono.just(true));
                MockServerWebExchange exchange = MockServerWebExchange
                                .from(get("/publiclink/api/v1/publish/yoga/env01/book")
                                                .header("Authorization", "Bearer stale-token"));

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                verify(chain, never()).filter(any());
                assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                verify(sessionActivityService, never()).touch(anyString());
        }

        @Test
        void invalidTokenContinuesAnonymously() {
                when(jwtTokenProducer.isTokenValid(anyString())).thenReturn(false);
                MockServerWebExchange exchange = MockServerWebExchange
                                .from(get("/publiclink/admin/v1/paymentPlan/catalog")
                                                .header("Authorization", "Bearer expired-token"));

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                verify(chain, times(1)).filter(captor.capture());
                assertThat(captor.getValue().getRequest().getHeaders().getFirst(FilterConstant.USER_ID_HEADER))
                                .isNull();
        }

        @Test
        void refreshTokenTypeIsRejectedWith401AndNeverReachesTheChain() {
                Claims claims = mock(Claims.class);
                when(jwtTokenProducer.isTokenValid("refresh-token")).thenReturn(true);
                when(jwtTokenProducer.getUsernameFromToken("refresh-token")).thenReturn(Mono.just("admin"));
                when(jwtTokenProducer.extractClaims("refresh-token")).thenReturn(claims);
                when(claims.get(eq(FilterConstant.TOKEN_TYPE_CLAIM), eq(String.class)))
                                .thenReturn(FilterConstant.REFRESH_TOKEN_TYPE);
                MockServerWebExchange exchange = MockServerWebExchange
                                .from(get("/publiclink/admin/v1/paymentPlan/catalog")
                                                .header("Authorization", "Bearer refresh-token"));

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                verify(chain, never()).filter(any());
                assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        @Test
        void tokenWithoutRolesContinuesAnonymously() {
                stubValidAccessToken("no-role-token", "admin", List.of());
                MockServerWebExchange exchange = MockServerWebExchange
                                .from(get("/publiclink/admin/v1/paymentPlan/catalog")
                                                .header("Authorization", "Bearer no-role-token"));

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                verify(chain, times(1)).filter(captor.capture());
                assertThat(captor.getValue().getRequest().getHeaders().getFirst(FilterConstant.USER_ID_HEADER))
                                .isNull();
        }

        /**
         * Multi-role: one account can be a seller AND a writer, and a downstream
         * service
         * has to be able to see both without calling the account service per request.
         * The authority list is what the gateway's own role matchers evaluate, so if
         * only
         * the first role reached the context, WRITER would be invisible to
         * hasAnyAuthority and the news gate would refuse every seller.
         */
        @Test
        void everyRoleInTheTokenBecomesAnAuthorityAndTravelsDownstream() {
                stubValidAccessToken("multi-token", "user01", List.of("SELLER", "WRITER"));
                MockServerWebExchange exchange = MockServerWebExchange.from(get("/news/api/v1/posts")
                                .header("Authorization", "Bearer multi-token"));

                AtomicReference<SecurityContext> securityContextSeen = new AtomicReference<>();
                when(chain.filter(any())).thenReturn(ReactiveSecurityContextHolder.getContext()
                                .doOnNext(securityContextSeen::set)
                                .onErrorResume(e -> Mono.empty())
                                .then());
                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                assertThat(securityContextSeen.get()).isNotNull();
                assertThat(securityContextSeen.get().getAuthentication().getAuthorities())
                                .extracting(authority -> authority.getAuthority())
                                .containsExactly("SELLER", "WRITER");

                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                verify(chain, times(1)).filter(captor.capture());
                assertThat(captor.getValue().getRequest().getHeaders().getFirst(FilterConstant.USER_ROLES_HEADER))
                                .isEqualTo("SELLER,WRITER");
        }

        /**
         * X-User-Roles is a gateway verdict, never a client claim. A browser that sends
         * {@code X-User-Roles: Admin} alongside its own seller token must arrive
         * downstream with only what ITS token said - otherwise every account could
         * promote itself with a curl flag.
         */
        @Test
        void spoofedRolesHeaderIsReplacedByTheTokenRoles() {
                stubValidAccessToken("multi-token", "user01", List.of("SELLER"));
                MockServerWebExchange exchange = MockServerWebExchange.from(get("/news/api/v1/posts")
                                .header("Authorization", "Bearer multi-token")
                                .header(FilterConstant.USER_ROLES_HEADER, "Admin,Badminton_Admin"));

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                verify(chain, times(1)).filter(captor.capture());
                assertThat(captor.getValue().getRequest().getHeaders().get(FilterConstant.USER_ROLES_HEADER))
                                .containsExactly("SELLER");
        }

        @Test
        void spoofedRolesHeaderIsStrippedForAnonymousRequests() {
                MockServerWebExchange exchange = MockServerWebExchange.from(get("/news/api/v1/posts")
                                .header(FilterConstant.USER_ROLES_HEADER, "Admin"));

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                verify(chain, times(1)).filter(captor.capture());
                assertThat(captor.getValue().getRequest().getHeaders().getFirst(FilterConstant.USER_ROLES_HEADER))
                                .isNull();
        }

        /**
         * A token minted before multi-role carries a single {@code role} claim and no
         * {@code roles} list. Such a session must keep working through a gateway
         * redeploy rather than logging everybody out at once.
         */
        @Test
        void aLegacySingleRoleClaimStillAuthenticates() {
                Claims claims = mock(Claims.class);
                when(jwtTokenProducer.isTokenValid("legacy-token")).thenReturn(true);
                when(jwtTokenProducer.getUsernameFromToken("legacy-token")).thenReturn(Mono.just("user01"));
                when(jwtTokenProducer.extractClaims("legacy-token")).thenReturn(claims);
                when(claims.get(FilterConstant.TOKEN_TYPE_CLAIM, String.class))
                                .thenReturn(FilterConstant.ACCESS_TOKEN_TYPE);
                when(claims.get(FilterConstant.ROLES_CLAIM)).thenReturn(null);
                when(claims.get("role", String.class)).thenReturn("SELLER");
                MockServerWebExchange exchange = MockServerWebExchange.from(get("/publiclink/api/v1/seller/courts")
                                .header("Authorization", "Bearer legacy-token"));

                StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                verify(chain, times(1)).filter(captor.capture());
                assertThat(captor.getValue().getRequest().getHeaders().getFirst(FilterConstant.USER_ROLES_HEADER))
                                .isEqualTo("SELLER");
        }

        /**
         * Exercise the real security rules and BOTH existing registrations: inside
         * Spring Security first, then the standalone component. No application,
         * network, Redis, or database is started by this harness.
         */
        private WebFilterChain currentGatewayChain() {
                RateLimitingWebFilter rateLimiter = mock(RateLimitingWebFilter.class);
                when(rateLimiter.filter(any(), any()))
                                .thenAnswer(invocation -> ((WebFilterChain) invocation.getArgument(1))
                                                .filter(invocation.getArgument(0)));
                SecurityConfig config = new SecurityConfig();
                ReflectionTestUtils.setField(config, "rateLimitingWebFilter", rateLimiter);
                ReflectionTestUtils.setField(config, "jwtAuthenticationWebFilter", filter);
                CorsConfigurationSource cors = exchange -> null;
                SecurityWebFilterChain security = ReflectionTestUtils.invokeMethod(config,
                                "securityWebFilterChain", ServerHttpSecurity.http(), cors);
                WebFilterChainProxy proxy = new WebFilterChainProxy(security);
                return exchange -> proxy.filter(exchange, forwarded -> filter.filter(forwarded, chain));
        }

        private MockServerHttpRequest.BodyBuilder publicRequest(String path, String contextPath) {
                return MockServerHttpRequest.post(contextPath + path).contextPath(contextPath)
                                .header(FilterConstant.USER_ID_HEADER, "forged-user")
                                .header(FilterConstant.USER_ROLES_HEADER, "Admin")
                                .header(FilterConstant.TRACE_ID_HEADER, "forged-trace")
                                .header(FilterConstant.AUTH_TIMESTAMP_HEADER, "forged-timestamp");
        }

        private String stubUnusableCredentials(String scenario) {
                switch (scenario) {
                        case "empty-header":
                                return "";
                        case "blank-header":
                                return "   ";
                        case "basic":
                                return "Basic forged";
                        case "missing-bearer-space":
                                return "Bearer";
                        case "empty-bearer":
                                return "Bearer ";
                        case "expired", "invalid":
                                return "Bearer " + scenario;
                        default:
                                break;
                }
                Claims claims = stubValidAccessToken(scenario, "buyer01", List.of("SELLER"));
                switch (scenario) {
                        case "roleless":
                                when(claims.get(FilterConstant.ROLES_CLAIM)).thenReturn(List.of());
                                break;
                        case "malformed-roles":
                                when(claims.get(FilterConstant.ROLES_CLAIM)).thenReturn(List.of(123));
                                break;
                        case "blank-role":
                                when(claims.get(FilterConstant.ROLES_CLAIM)).thenReturn(List.of(" "));
                                break;
                        case "refresh", "unknown-type":
                                when(claims.get(FilterConstant.TOKEN_TYPE_CLAIM, String.class)).thenReturn(scenario);
                                break;
                        case "missing-type":
                                when(claims.get(FilterConstant.TOKEN_TYPE_CLAIM, String.class)).thenReturn(null);
                                break;
                        case "malformed-type":
                                when(claims.get(FilterConstant.TOKEN_TYPE_CLAIM, String.class))
                                                .thenThrow(new IllegalArgumentException("Not a string claim"));
                                break;
                        case "async-verifier-error":
                                when(jwtTokenProducer.getUsernameFromToken(scenario)).thenReturn(Mono
                                                .<String>error(new IllegalStateException(
                                                                "Verifier failed asynchronously"))
                                                .subscribeOn(Schedulers.parallel()));
                                break;
                        case "sync-verifier-error":
                                when(jwtTokenProducer.isTokenValid(scenario))
                                                .thenThrow(new IllegalArgumentException(
                                                                "Verifier failed synchronously"));
                                break;
                        case "claims-error":
                                when(jwtTokenProducer.extractClaims(scenario))
                                                .thenThrow(new IllegalArgumentException(
                                                                "Claims could not be verified"));
                                break;
                        case "empty-subject":
                                when(jwtTokenProducer.getUsernameFromToken(scenario)).thenReturn(Mono.empty());
                                break;
                        case "blank-subject":
                                when(jwtTokenProducer.getUsernameFromToken(scenario)).thenReturn(Mono.just(" "));
                                break;
                        default:
                                throw new IllegalArgumentException("Unknown test scenario: " + scenario);
                }
                return "Bearer " + scenario;
        }

        static Stream<Arguments> rejectedYogaCredentials() {
                return Stream.of("empty-header", "blank-header", "basic", "missing-bearer-space", "empty-bearer",
                                "expired", "invalid", "roleless", "malformed-roles", "blank-role", "refresh",
                                "unknown-type", "missing-type", "malformed-type", "async-verifier-error",
                                "sync-verifier-error", "claims-error", "empty-subject", "blank-subject")
                                .flatMap(scenario -> Stream.of("", "/apiGateway")
                                                .map(context -> Arguments.of(scenario, context)));
        }

        @ParameterizedTest(name = "{0}, context={1}")
        @MethodSource("rejectedYogaCredentials")
        void suppliedUnusableYogaCredentialsReturn401WithoutInvokingDownstream(String scenario, String contextPath) {
                String authorization = stubUnusableCredentials(scenario);
                MockServerWebExchange exchange = MockServerWebExchange.from(
                                publicRequest("/publiclink/api/v1/publish/yoga/env01/book", contextPath)
                                                .header(FilterConstant.AUTHORIZATION_HEADER, authorization));

                StepVerifier.create(currentGatewayChain().filter(exchange)).verifyComplete();

                verify(chain, never()).filter(any());
                assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                assertThat(exchange.getResponse().isCommitted()).isTrue();
                StepVerifier.create(exchange.getResponse().getBodyAsString())
                                .assertNext(body -> assertThat(body).contains("\"error\":\"Unauthorized\""))
                                .verifyComplete();
        }

        @ParameterizedTest
        @ValueSource(strings = { "", "/apiGateway" })
        void missingYogaAuthorizationRemainsAnonymousAndStripsAllForwardedIdentity(String contextPath) {
                MockServerWebExchange exchange = MockServerWebExchange.from(
                                publicRequest("/publiclink/api/v1/publish/yoga/env01/book", contextPath));

                StepVerifier.create(currentGatewayChain().filter(exchange)).verifyComplete();

                assertAnonymousForwarding(exchange);
                verifyNoInteractions(jwtTokenProducer);
        }

        @ParameterizedTest
        @CsvSource({ "'', false", "/apiGateway, false", "'', true", "/apiGateway, true" })
        void validYogaAccessTokenRetainsVerifiedIdentityThroughBothRegistrations(String contextPath,
                        boolean legacyRole) {
                Claims claims = stubValidAccessToken("good-token", "buyer01", List.of("SELLER"));
                if (legacyRole) {
                        when(claims.get(FilterConstant.ROLES_CLAIM)).thenReturn(null);
                        when(claims.get("role", String.class)).thenReturn("SELLER");
                }
                MockServerWebExchange exchange = MockServerWebExchange.from(
                                publicRequest("/publiclink/api/v1/publish/yoga/env01/book", contextPath)
                                                .header(FilterConstant.AUTHORIZATION_HEADER, "Bearer good-token"));
                AtomicReference<SecurityContext> seen = new AtomicReference<>();
                when(chain.filter(any())).thenReturn(ReactiveSecurityContextHolder.getContext()
                                .doOnNext(seen::set).then());

                StepVerifier.create(currentGatewayChain().filter(exchange)).verifyComplete();

                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                verify(chain, times(1)).filter(captor.capture());
                verify(jwtTokenProducer, times(2)).isTokenValid("good-token");
                var headers = captor.getValue().getRequest().getHeaders();
                assertThat(headers.get(FilterConstant.USER_ID_HEADER)).containsExactly("buyer01");
                assertThat(headers.get(FilterConstant.USER_ROLES_HEADER)).containsExactly("SELLER");
                assertThat(headers.getFirst(FilterConstant.TRACE_ID_HEADER)).isNotBlank().isNotEqualTo("forged-trace");
                assertThat(headers.getFirst(FilterConstant.AUTH_TIMESTAMP_HEADER))
                                .isNotBlank().isNotEqualTo("forged-timestamp");
                assertThat(seen.get()).isNotNull();
                assertThat(seen.get().getAuthentication().getName()).isEqualTo("buyer01");
                assertThat(seen.get().getAuthentication().isAuthenticated()).isTrue();
                assertThat(seen.get().getAuthentication().getAuthorities())
                                .extracting(authority -> authority.getAuthority()).containsExactly("SELLER");
        }

        @ParameterizedTest
        @ValueSource(strings = { "", "/apiGateway" })
        void secondRegistrationCannotDowngradeYogaToAnonymous(String contextPath) {
                stubValidAccessToken("expires-between-passes", "buyer01", List.of("SELLER"));
                when(jwtTokenProducer.isTokenValid("expires-between-passes")).thenReturn(true, false);
                MockServerWebExchange exchange = MockServerWebExchange.from(
                                publicRequest("/publiclink/api/v1/publish/yoga/env01/book", contextPath)
                                                .header(FilterConstant.AUTHORIZATION_HEADER,
                                                                "Bearer expires-between-passes"));

                StepVerifier.create(currentGatewayChain().filter(exchange)).verifyComplete();

                verify(jwtTokenProducer, times(2)).isTokenValid("expires-between-passes");
                verify(chain, never()).filter(any());
                assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        @ParameterizedTest
        @ValueSource(strings = { "/publiclink/api/v1/publish/yoga", "/publiclink/api/v1/publish/yoga/",
                        "/publiclink/api/v1/publish/yoga/env01/sessions" })
        void entireYogaNamespaceRejectsInvalidCredentials(String path) {
                MockServerWebExchange exchange = MockServerWebExchange.from(
                                publicRequest(path, "/apiGateway").header(FilterConstant.AUTHORIZATION_HEADER,
                                                "Bearer invalid"));

                StepVerifier.create(currentGatewayChain().filter(exchange)).verifyComplete();

                verify(chain, never()).filter(any());
                assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        static Stream<Arguments> unrelatedPublicRequests() {
                return Stream.of("/publiclink/api/v1/publish/plans", "/publiclink/api/v1/publish/yoga-other/book",
                                "/publiclink/api/v1/publish/other/yoga/book", "/api/v1/auth/refresh")
                                .flatMap(path -> Stream.of("", "/apiGateway").flatMap(context -> Stream
                                                .of("empty-header", "basic", "expired", "roleless", "malformed-roles",
                                                                "async-verifier-error", "claims-error")
                                                .map(scenario -> Arguments.of(path, context, scenario))));
        }

        @ParameterizedTest(name = "{0}, context={1}, {2}")
        @MethodSource("unrelatedPublicRequests")
        void unrelatedPublicRoutesKeepAnonymousFallback(String path, String contextPath, String scenario) {
                MockServerWebExchange exchange = MockServerWebExchange.from(publicRequest(path, contextPath)
                                .header(FilterConstant.AUTHORIZATION_HEADER, stubUnusableCredentials(scenario)));

                StepVerifier.create(currentGatewayChain().filter(exchange)).verifyComplete();

                assertAnonymousForwarding(exchange);
        }

        @ParameterizedTest
        @ValueSource(strings = { "", "/apiGateway" })
        void unrelatedPublicRouteStillRejectsRefreshTokenType(String contextPath) {
                MockServerWebExchange exchange = MockServerWebExchange.from(
                                publicRequest("/publiclink/api/v1/publish/plans", contextPath)
                                                .header(FilterConstant.AUTHORIZATION_HEADER,
                                                                stubUnusableCredentials("refresh")));

                StepVerifier.create(currentGatewayChain().filter(exchange)).verifyComplete();

                verify(chain, never()).filter(any());
                assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        private void assertAnonymousForwarding(MockServerWebExchange exchange) {
                ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
                verify(chain, times(1)).filter(captor.capture());
                assertThat(exchange.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.UNAUTHORIZED);
                assertThat(captor.getValue().getRequest().getHeaders()).doesNotContainKeys(
                                FilterConstant.USER_ID_HEADER, FilterConstant.USER_ROLES_HEADER,
                                FilterConstant.TRACE_ID_HEADER, FilterConstant.AUTH_TIMESTAMP_HEADER);
        }

        @ParameterizedTest
        @ValueSource(strings = { "", "/apiGateway" })
        void yogaDownstreamErrorIsNotConvertedTo401OrRetried(String contextPath) {
                stubValidAccessToken("good-token", "buyer01", List.of("SELLER"));
                IllegalStateException failure = new IllegalStateException("Booking service unavailable");
                when(chain.filter(any())).thenReturn(Mono.error(failure));
                MockServerWebExchange exchange = MockServerWebExchange.from(
                                publicRequest("/publiclink/api/v1/publish/yoga/env01/book", contextPath)
                                                .header(FilterConstant.AUTHORIZATION_HEADER, "Bearer good-token"));

                StepVerifier.create(currentGatewayChain().filter(exchange))
                                .expectErrorMatches(error -> error == failure).verify();

                verify(chain, times(1)).filter(any());
                assertThat(exchange.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.UNAUTHORIZED);
        }
}
