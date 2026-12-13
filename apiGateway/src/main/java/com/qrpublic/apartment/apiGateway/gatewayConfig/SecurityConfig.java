package com.qrpublic.apartment.apiGateway.gatewayConfig;

import com.qrpublic.apartment.adapter.security.Role;
import com.qrpublic.apartment.apiGateway.constant.FilterConstant;
import com.qrpublic.apartment.apiGateway.filter.JwtAuthenticationWebFilter;
import com.qrpublic.apartment.apiGateway.filter.RateLimitingWebFilter;
import com.qrpublic.apartment.apiGateway.service.ApiUserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.http.HttpMessageConverters;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.authentication.UserDetailsRepositoryReactiveAuthenticationManager;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

        @Autowired
        RateLimitingWebFilter rateLimitingWebFilter;

        @Autowired
        JwtAuthenticationWebFilter jwtAuthenticationWebFilter;

        @Autowired
        ApiUserService apiUserService;

        @Bean
        PasswordEncoder passwordEncoder() {
                return new BCryptPasswordEncoder();
        }

        @Bean
        ReactiveAuthenticationManager reactiveAuthenticationManager(ReactiveUserDetailsService userDetailsService,
                        PasswordEncoder passwordEncoder) {
                UserDetailsRepositoryReactiveAuthenticationManager authenticationManager = new UserDetailsRepositoryReactiveAuthenticationManager(
                                userDetailsService);
                authenticationManager.setPasswordEncoder(passwordEncoder);
                return authenticationManager;
        }

        @Bean
        SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http,
                        CorsConfigurationSource corsConfigurationSource) {
                http
                                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                                .cors(corsSpec -> corsSpec.configurationSource(corsConfigurationSource))
                                .authorizeExchange(exchanges -> exchanges
                                                .pathMatchers(
                                                                "/api/v1/auth/**", // Includes /basic, /refresh,
                                                                                   // /logout, /public-key
                                                                "/actuator/**",
                                                                "/security/v1/public/**",
                                                                // Chat bridge, public half (chat-app owns this
                                                                // namespace): visitors are
                                                                // recognised by device identity, not by an account. The
                                                                // Zalo webhook and
                                                                // the OAuth consent callback live here too - both are
                                                                // authenticated by
                                                                // Zalo's signature / single-use state instead of a JWT.
                                                                // The console half
                                                                // (/chat/admin/v1/chat/**) is intentionally absent, so
                                                                // it stays behind
                                                                // the JWT requirement below.
                                                                "/chat/api/v1/chat/**",
                                                                // One exception on the admin side: EventSource cannot
                                                                // send an
                                                                // Authorization header, so the console stream is opened
                                                                // with a
                                                                // single-use, sixty-second ticket that chat-app issued
                                                                // over this
                                                                // very gateway and validates itself. Everything else
                                                                // under
                                                                // /chat/admin/** still requires the JWT.
                                                                "/chat/admin/v1/chat/stream",
                                                                // Comment service, public read half (comment-app owns
                                                                // this
                                                                // namespace): anonymous buyers see the discussion on a
                                                                // sale link. Writes live under
                                                                // /comment/api/v1/comments/**
                                                                // and intentionally stay on the authenticated
                                                                // catch-all.
                                                                "/comment/api/v1/public/**",
                                                                // News service, public half (news-app owns this
                                                                // namespace): anonymous visitors browse the feed and
                                                                // read posts, and may vote or count a share — liking
                                                                // needs no account, so both writes live under
                                                                // /api/v1/public/** and carry the viewer key news-app
                                                                // resolves. Creating, editing and deleting a post live
                                                                // under /news/api/v1/posts/** and stay on the
                                                                // authenticated catch-all.
                                                                "/news/api/v1/public/**",
                                                                "/publiclink/api/v1/publish/**",
                                                                // Buyer-facing short links: /s/<slug> maps
                                                                // to publiclink-app's read-only resolver,
                                                                // which only answers a 302 to the page
                                                                // route. Every mutation stays behind the
                                                                // authenticated rules above/below.
                                                                "/s/**")// temporary allow user
                                                                                                // creation without auth
                                                                                                // for
                                                                                                // testing
                                                .permitAll()
                                                // Internal service writes (for example booking chat messages)
                                                // must never be exposed through the public gateway.
                                                .pathMatchers("/chat/internal/**")
                                                .denyAll()
                                                // Comment moderation deletes and count lookups are service-to-
                                                // service only; the comment-app routes are reachable directly.
                                                .pathMatchers("/comment/internal/**")
                                                .denyAll()
                                                // News service-to-service surface (comment-app asking whether the
                                                // post behind a thread is still live). Same reasoning: denied at
                                                // the gateway so only the protected network can call it.
                                                .pathMatchers("/news/internal/**")
                                                .denyAll()
                                                // publiclink-app's service-to-service surface (news-app handing
                                                // over a moderation ask for the notification/chat/email
                                                // fan-out). Never reachable through the public gateway.
                                                .pathMatchers("/publiclink/internal/**")
                                                .denyAll()
                                                // Local-only admin password change: an operator curl on the server
                                                // itself,
                                                // never a browser. Denied here so that not even an Admin JWT can reach
                                                // it
                                                // from the internet; InternalOnlyWebFilter enforces the same rule
                                                // inside the
                                                // user service. Must precede the admin-role rule below, which would
                                                // otherwise match these paths first.
                                                .pathMatchers("/api/v1/user/admin/internal/passChangeRequest",
                                                                "/api/v1/user/admin/internal/resetPassword")
                                                .denyAll()
                                                // Server-side-only admin registration: admin roles only
                                                // (authorities carry plain role strings, no ROLE_ prefix)
                                                .pathMatchers("/api/v1/user/admin/internal/**")
                                                .hasAnyAuthority(Role.adminAuthorities())
                                                // Chat console push registration. Admin roles only,
                                                // because chat-app's fan-out targets EVERY stored
                                                // subscription without filtering by recipient: a
                                                // seller who registered here would be pushed other
                                                // people's customer conversations. The path is
                                                // otherwise on the authenticated catch-all, which a
                                                // seller's valid JWT would satisfy.
                                                .pathMatchers("/chat/admin/v1/chat/push/**")
                                                .hasAnyAuthority(Role.adminAuthorities())
                                                // Payment plan administration and the environment/quota
                                                // listing live under /admin/v1: sellers hold a valid JWT too,
                                                // so the path has to be role-restricted here (publiclink-app
                                                // runs with method security disabled)
                                                .pathMatchers("/publiclink/admin/v1/**")
                                                .hasAnyAuthority(Role.adminAuthorities())
                                                // Guideline creation is the news module's only admin surface;
                                                // same reasoning as above, the plain-user post routes stay on
                                                // the authenticated catch-all.
                                                .pathMatchers("/news/api/v1/admin/**")
                                                .hasAnyAuthority(Role.adminAuthorities())
                                                // Comment moderation (delete a comment in any post with a
                                                // reason). Sellers hold a valid JWT too, so the admin
                                                // authorities have to be required here; comment-app also
                                                // re-checks the role before reading the body.
                                                .pathMatchers("/comment/api/v1/admin/**")
                                                .hasAnyAuthority(Role.adminAuthorities())
                                                // Authoring a news post needs WRITER, or an admin role.
                                                // Today any signed-in account could post, because this
                                                // namespace only sat on the authenticated catch-all. Reads,
                                                // votes and share counts are NOT here: they live under
                                                // /news/api/v1/public/** above and stay open to anonymous
                                                // visitors.
                                                .pathMatchers("/news/api/v1/posts", "/news/api/v1/posts/**")
                                                .hasAnyAuthority(Role.newsAuthorAuthorities())
                                                // Own profile picture for the header account menu. Must be
                                                // matched BEFORE the generic /api/v1/user/** permit-all rule
                                                // below, which exists for the server-to-server user calls.
                                                .pathMatchers("/api/v1/user/avatar")
                                                .authenticated()
                                                // Account administration (list, grant, revoke, activate,
                                                // deactivate, edit, remove) is reached by publiclink-app
                                                // server-to-server only. Left on the permit-all rule below it
                                                // would be an unauthenticated privilege-escalation endpoint:
                                                // anyone could grant themselves Admin.
                                                .pathMatchers("/api/v1/user/manage/**")
                                                .denyAll()
                                                // Own-password change is called by publiclink-app
                                                // server-to-server with the identity it already read from
                                                // the JWT. Left on the permit-all rule below it would be a
                                                // public write, so it is denied from the outside.
                                                .pathMatchers("/api/v1/user/changeOwnPassword")
                                                .denyAll()
                                                // Password readiness is an internal account-service read used
                                                // by seller plan lists and buyer booking checks. It returns no
                                                // credential material and is not a browser-facing endpoint.
                                                .pathMatchers("/api/v1/user/passwordStatus")
                                                .denyAll()
                                                // PUT /api/v1/user/{username} writes role and is_active
                                                // straight from the request body. Multi-role makes an
                                                // unauthenticated write here a way to hand out any role in the
                                                // registry, so the route is closed to the internet; the only
                                                // caller, publiclink-app, reaches the service directly.
                                                // Declared after /api/v1/user/avatar so that rule still wins.
                                                .pathMatchers(HttpMethod.PUT, "/api/v1/user/*")
                                                .denyAll()
                                                .pathMatchers("/api/v1/user/**")
                                                .permitAll()
                                                .anyExchange().authenticated())
                                .addFilterAt(rateLimitingWebFilter, SecurityWebFiltersOrder.FIRST)
                                .addFilterAt(jwtAuthenticationWebFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                                .formLogin(ServerHttpSecurity.FormLoginSpec::disable);
                return http.build();
        }

        @Bean
        CorsConfigurationSource corsConfigurationSource() {
                CorsConfiguration configuration = new CorsConfiguration();
                configuration.setAllowedOriginPatterns(List.of("*"));
                configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS"));
                configuration.setAllowedHeaders(List.of("*"));
                configuration.setAllowCredentials(true);
                configuration.setExposedHeaders(List.of(
                                FilterConstant.USER_ID_HEADER,
                                FilterConstant.TRACE_ID_HEADER,
                                FilterConstant.AUTH_TIMESTAMP_HEADER,
                                FilterConstant.CONTENT_TYPE_OPTIONS_HEADER,
                                FilterConstant.FRAME_OPTIONS_HEADER,
                                FilterConstant.XSS_PROTECTION_HEADER));
                UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
                source.registerCorsConfiguration("/**", configuration);
                return source;
        }

        @Bean
        public HttpMessageConverters feignHttpMessageConverters() {
                return new HttpMessageConverters(new StringHttpMessageConverter()); // Example
        }
}
