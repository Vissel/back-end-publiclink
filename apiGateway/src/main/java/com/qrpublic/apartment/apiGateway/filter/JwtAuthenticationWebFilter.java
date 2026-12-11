package com.qrpublic.apartment.apiGateway.filter;

import com.qrpublic.apartment.apiGateway.authentication.JwtTokenProducer;
import com.qrpublic.apartment.apiGateway.authentication.UserSessionActivityService;
import com.qrpublic.apartment.apiGateway.constant.FilterConstant;
import io.jsonwebtoken.Claims;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Component
public class JwtAuthenticationWebFilter implements WebFilter, Ordered {

    private static final PathPattern PUBLIC_YOGA_PATH = new PathPatternParser()
            .parse("/publiclink/api/v1/publish/yoga/**");

    @Autowired
    private JwtTokenProducer jwtTokenProducer;

    @Autowired
    private UserSessionActivityService sessionActivityService;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String traceId = generateTraceId();
        // Identity headers are never accepted from the wire. The previous version
        // built a mutated request and discarded it, so the gateway forwarded
        // nothing and downstream services trusted whatever X-User-ID the browser
        // sent - spoofable on every permit-all route. Strip what arrived first,
        // then re-attach the values only from a validated JWT.
        final ServerWebExchange cleaned = exchange.mutate()
                .request(request -> request.headers(headers -> {
                    headers.remove(FilterConstant.USER_ID_HEADER);
                    headers.remove(FilterConstant.USER_ROLES_HEADER);
                    headers.remove(FilterConstant.TRACE_ID_HEADER);
                    headers.remove(FilterConstant.AUTH_TIMESTAMP_HEADER);
                }))
                .build();
        cleaned.getResponse().getHeaders().add(FilterConstant.TRACE_ID_HEADER, traceId);

        // Yoga permits genuine guests, but supplied credentials must never silently
        // become a guest booking. Match without the deployment context (/apiGateway)
        // and distinguish an absent header from an empty or malformed supplied one.
        boolean rejectUnauthenticated = PUBLIC_YOGA_PATH.matches(cleaned.getRequest().getPath().pathWithinApplication())
                && cleaned.getRequest().getHeaders().containsKey(FilterConstant.AUTHORIZATION_HEADER);

        // Token processing and downstream execution are deliberately separated.
        // The recovery below covers ONLY token handling: it used to wrap
        // chain.filter as well, so a downstream failure was caught as a
        // "username extraction" problem and the chain was re-entered on the
        // already-routed exchange - NettyRoutingFilter then skipped routing
        // and the browser received an empty HTTP 200. Downstream errors now
        // propagate untouched to the GlobalExceptionHandler.
        // Defer only the scoped case so synchronous verifier failures also become
        // 401s there, without changing error handling on unrelated routes.
        Mono<Authentication> resolved = rejectUnauthenticated
                ? Mono.defer(() -> resolveAuthentication(cleaned, traceId, true))
                : resolveAuthentication(cleaned, traceId, false);
        return resolved
                .onErrorResume(e -> {
                    log.warn("Token could not be used, {} | TraceID: {} | Path: {} | Error: {}",
                            rejectUnauthenticated ? "rejecting credentials" : "continuing anonymously",
                            traceId, cleaned.getRequest().getPath().value(), e.getMessage());
                    return unauthenticated(cleaned, traceId, rejectUnauthenticated);
                })
                .flatMap(authentication -> {
                    Mono<Void> continued = chain.filter(authentication.exchange());
                    if (authentication.securityContext() != null) {
                        continued = continued.contextWrite(ReactiveSecurityContextHolder
                                .withSecurityContext(Mono.just(authentication.securityContext())));
                    }
                    return continued;
                });
    }

    private Mono<Authentication> unauthenticated(ServerWebExchange cleaned, String traceId,
            boolean rejectUnauthenticated) {
        if (rejectUnauthenticated) {
            return sendUnauthorized(cleaned, "Invalid Authorization credentials. Access token required.", traceId)
                    .then(Mono.empty());
        }
        return Mono.just(Authentication.anonymous(cleaned));
    }

    /**
     * Decides how the request travels onward WITHOUT ever invoking the chain:
     * anonymous pass-through, an authenticated forwarded exchange, or an empty
     * Mono once a 401 has been written (nothing may continue after that).
     */
    private Mono<Authentication> resolveAuthentication(ServerWebExchange cleaned, String traceId,
            boolean rejectUnauthenticated) {
        String authHeader = cleaned.getRequest().getHeaders().getFirst(FilterConstant.AUTHORIZATION_HEADER);
        if (authHeader == null || !authHeader.startsWith(FilterConstant.BEARER_PREFIX)) {
            log.debug("No usable Bearer Authorization header present | TraceID: {} | Path: {}", traceId,
                    cleaned.getRequest().getPath().value());
            return unauthenticated(cleaned, traceId, rejectUnauthenticated);
        }

        String token = authHeader.substring(FilterConstant.BEARER_PREFIX.length());
        if (!jwtTokenProducer.isTokenValid(token)) {
            log.warn("Expired or invalid JWT token | TraceID: {} | Path: {}", traceId,
                    cleaned.getRequest().getPath().value());
            return unauthenticated(cleaned, traceId, rejectUnauthenticated);
        }

        Mono<String> usernameFromToken = jwtTokenProducer.getUsernameFromToken(token);
        if (rejectUnauthenticated) {
            usernameFromToken = usernameFromToken.filter(username -> !username.isBlank())
                    .switchIfEmpty(Mono.error(new IllegalArgumentException("Username claim required")));
        }
        return usernameFromToken
                .flatMap(username -> {
                    // Banking security: Validate token type is 'access' (not 'refresh')
                    var claims = jwtTokenProducer.extractClaims(token);
                    String tokenType = claims.get(FilterConstant.TOKEN_TYPE_CLAIM, String.class);

                    if (!FilterConstant.ACCESS_TOKEN_TYPE.equals(tokenType)) {
                        log.warn(
                                "Invalid token type for authentication: {} | Expected: access | TraceID: {} | Path: {}",
                                tokenType, traceId, cleaned.getRequest().getPath().value());
                        return sendUnauthorized(cleaned, "Invalid token type. Access token required.", traceId)
                                .then(Mono.<Authentication>empty());
                    }

                    List<String> roles = extractRoles(claims);

                    if (roles.isEmpty()) {
                        log.warn("No roles found for user: {} | TraceID: {} | Path: {}", username, traceId,
                                cleaned.getRequest().getPath().value());
                        return unauthenticated(cleaned, traceId, rejectUnauthenticated);
                    }

                    // Idle-session enforcement: admins are exempt. Everyone else
                    // must have interacted within session.idle-expiration, or the
                    // token is treated as dead and the request continues
                    // unauthenticated - a protected route then answers 401, which
                    // drives the SPA's refresh -> session-expired -> logout flow.
                    if (UserSessionActivityService.isAdminUser(roles)) {
                        return Mono.just(buildAuthenticatedExchange(cleaned, traceId, username, roles));
                    }
                    return sessionActivityService.isIdleExpired(username)
                            .flatMap(idleExpired -> {
                                if (idleExpired) {
                                    log.warn(
                                            "Session expired due to inactivity | User: {} | TraceID: {} | Path: {}",
                                            username, traceId, cleaned.getRequest().getPath().value());
                                    return unauthenticated(cleaned, traceId, rejectUnauthenticated);
                                }
                                // Fail open on a Redis write failure: the refresh flow
                                // validates against Redis anyway, so an outage would end
                                // the session there without piling on here.
                                return sessionActivityService.touch(username)
                                        .thenReturn(buildAuthenticatedExchange(cleaned, traceId, username, roles));
                            });
                });
    }

    /**
     * Builds the forwarded, authenticated exchange (identity headers, security
     * context, response headers) for a verified token. Pure construction: it
     * never touches the chain.
     */
    private Authentication buildAuthenticatedExchange(ServerWebExchange cleaned, String traceId, String username,
            List<String> roles) {
        // Create authentication object
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                username, null,
                roles.stream().map(SimpleGrantedAuthority::new).collect(Collectors.toList()));

        // Set authentication in security context
        SecurityContext context = new SecurityContextImpl(authentication);

        log.info("Valid JWT token for user: {} | TraceID: {} | Path: {} | Roles: {}", username,
                traceId, cleaned.getRequest().getPath().value(), roles);

        // Forward the authenticated identity downstream. Mutating the
        // request alone is not enough: the new request has to travel to
        // the chain inside a mutated exchange.
        ServerWebExchange forwarded = cleaned.mutate()
                .request(request -> request
                        .header(FilterConstant.USER_ID_HEADER, username)
                        // Roles travel alongside the identity so a downstream
                        // service can enforce a role without calling the account
                        // service per request. Only ever derived from a validated
                        // JWT - the inbound value was stripped above.
                        .header(FilterConstant.USER_ROLES_HEADER, String.join(",", roles))
                        .header(FilterConstant.TRACE_ID_HEADER, traceId)
                        .header(FilterConstant.AUTH_TIMESTAMP_HEADER,
                                String.valueOf(System.currentTimeMillis())))
                .build();

        // Add security headers to response
        forwarded.getResponse().getHeaders().add(FilterConstant.USER_ID_HEADER, username);
        forwarded.getResponse().getHeaders().add(FilterConstant.CONTENT_TYPE_OPTIONS_HEADER,
                FilterConstant.CONTENT_TYPE_OPTIONS_VALUE);
        forwarded.getResponse().getHeaders().add(FilterConstant.FRAME_OPTIONS_HEADER,
                FilterConstant.FRAME_OPTIONS_VALUE);
        forwarded.getResponse().getHeaders().add(FilterConstant.XSS_PROTECTION_HEADER,
                FilterConstant.XSS_PROTECTION_VALUE);

        return new Authentication(forwarded, context);
    }

    /**
     * Where the request goes after token processing: the (cleaned or forwarded)
     * exchange plus, for authenticated callers, the security context to write.
     * A null context means anonymous.
     */
    private record Authentication(ServerWebExchange exchange, SecurityContext securityContext) {
        static Authentication anonymous(ServerWebExchange exchange) {
            return new Authentication(exchange, null);
        }
    }

    private boolean duplicatedRequest(ServerWebExchange exchange) {
        return exchange.getResponse().getHeaders().containsKey(FilterConstant.TRACE_ID_HEADER)
                && exchange.getResponse().getHeaders().containsKey(FilterConstant.USER_ID_HEADER);
    }

    /**
     * Reads the role list out of claims that were already parsed and verified.
     * Falls back to the single legacy {@code role} claim, because a token issued
     * before multi-role carries only that one.
     *
     * <p>
     * Values are passed through exactly as stored. The gateway's own matchers are
     * case-sensitive, so normalising here would silently change who is an admin.
     */
    private List<String> extractRoles(Claims claims) {
        try {
            Object rolesObj = claims.get(FilterConstant.ROLES_CLAIM);
            if (rolesObj instanceof List<?> roles && !roles.isEmpty()) {
                @SuppressWarnings("unchecked")
                List<String> roleList = (List<String>) roles;
                return roleList;
            }
            String role = claims.get("role", String.class);
            if (role != null && !role.isBlank()) {
                return List.of(role);
            }
        } catch (Exception e) {
            log.debug("Failed to read roles from claims: {}", e.getMessage());
        }
        return List.of();
    }

    /**
     * Generates a unique trace ID for request tracking and audit purposes.
     * Used for banking system compliance and debugging.
     *
     * @return UUID-based trace ID
     */
    private String generateTraceId() {
        return UUID.randomUUID().toString();
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 10; // After rate limiting
    }

    /**
     * Sends a 401 Unauthorized response with error details
     */
    private Mono<Void> sendUnauthorized(ServerWebExchange exchange, String errorMessage, String traceId) {
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        exchange.getResponse().getHeaders().add("X-Error-Message", errorMessage);
        exchange.getResponse().getHeaders().add(FilterConstant.TRACE_ID_HEADER, traceId);
        exchange.getResponse().getHeaders().add("Content-Type", "application/json");

        String jsonResponse = String.format("{\"error\":\"Unauthorized\",\"message\":\"%s\",\"traceId\":\"%s\"}",
                errorMessage, traceId);

        return exchange.getResponse()
                .writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(jsonResponse.getBytes())));
    }
}
