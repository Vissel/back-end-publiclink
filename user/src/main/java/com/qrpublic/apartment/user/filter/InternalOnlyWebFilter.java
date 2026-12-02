package com.qrpublic.apartment.user.filter;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Optional;
import java.util.Set;

/**
 * Restricts the internal admin registration endpoints to the server host.
 *
 * Behind nginx every hop looks like localhost, so the socket remote address is
 * not enough: the true client address arrives in X-Real-IP, which nginx
 * overwrites from $remote_addr. Allow only when BOTH the immediate hop is
 * loopback AND X-Real-IP is absent (direct local call) or itself loopback.
 *
 * The password-change routes get a second, stricter test. In tunnel mode
 * cloudflared reaches nginx over loopback, so even a truthful X-Real-IP can be
 * made to look local by an outdated server config - while nginx always stamps
 * proxy headers on anything it forwarded. A plain {@code curl} on the box
 * carries none of them, so their presence alone disqualifies a request that
 * writes a password.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InternalOnlyWebFilter implements WebFilter {

    private static final String INTERNAL_PREFIX = "/api/v1/user/admin/internal";

    /** Routes that additionally must not look like they came through a proxy. */
    private static final Set<String> NO_PROXY_HEADER_PATHS = Set.of(
            INTERNAL_PREFIX + "/passChangeRequest",
            INTERNAL_PREFIX + "/resetPassword");

    private static final String[] PROXY_HEADERS = { "X-Forwarded-For", "X-Forwarded-Host", "Via",
            "CF-Connecting-IP" };

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (!path.contains(INTERNAL_PREFIX)) {
            return chain.filter(exchange);
        }

        boolean fromLoopback = Optional.ofNullable(exchange.getRequest().getRemoteAddress())
                .map(InetSocketAddress::getAddress)
                .map(InetAddress::isLoopbackAddress)
                .orElse(false);

        String realIp = exchange.getRequest().getHeaders().getFirst("X-Real-IP");
        boolean realIpLoopback = realIp == null || isLoopback(realIp);

        if (!fromLoopback || !realIpLoopback || viaProxy(path, exchange)) {
            exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
            return exchange.getResponse().setComplete();
        }
        return chain.filter(exchange);
    }

    /** True when a proxy handled this request, which a local curl cannot do. */
    private boolean viaProxy(String path, ServerWebExchange exchange) {
        boolean isPasswordRoute = NO_PROXY_HEADER_PATHS.stream().anyMatch(path::endsWith);
        if (!isPasswordRoute) {
            return false;
        }
        for (String header : PROXY_HEADERS) {
            if (exchange.getRequest().getHeaders().getFirst(header) != null) {
                return true;
            }
        }
        return false;
    }

    private boolean isLoopback(String ip) {
        try {
            return InetAddress.getByName(ip).isLoopbackAddress();
        } catch (Exception e) {
            return false;
        }
    }
}
