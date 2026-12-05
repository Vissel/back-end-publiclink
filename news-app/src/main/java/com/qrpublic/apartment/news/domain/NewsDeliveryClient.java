package com.qrpublic.apartment.news.domain;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The outbound half of moderation delivery: one service-authenticated call into
 * publiclink-app, which owns the notification, chat and email fan-out.
 *
 * <p>
 * news-app never talks to the chat or mail infrastructure itself.
 * publiclink-app
 * already holds the business user row (and therefore the only trustworthy email
 * address) plus the notification service and the mail sender, so routing the
 * delivery through it keeps one owner for "who is this poster and how do we
 * reach them".
 *
 * <p>
 * Credentials are configuration, never code and never logs. A missing id or key
 * fails CLOSED: the delivery is reported failed and retried by the outbox
 * instead of being sent anonymously. Calls run from scheduled worker threads,
 * never from a reactive event-loop thread, which is why the blocking wait is
 * safe here.
 */
@Slf4j
@Component
public class NewsDeliveryClient {

    private static final String SERVICE_ID_HEADER = "X-Service-ID";
    private static final String SERVICE_KEY_HEADER = "X-Service-Key";

    private final WebClient webClient;
    private final String serviceId;
    private final String serviceKey;
    private final Duration timeout;

    public NewsDeliveryClient(
            WebClient.Builder builder,
            @Value("${news.publiclink-service-url:http://127.0.0.1:9080}") String publiclinkUrl,
            @Value("${news.service-id:}") String serviceId,
            @Value("${news.service-key:}") String serviceKey,
            @Value("${news.delivery-timeout-ms:10000}") long timeoutMs) {
        this.webClient = builder.baseUrl(publiclinkUrl).build();
        this.serviceId = serviceId;
        this.serviceKey = serviceKey;
        this.timeout = Duration.ofMillis(timeoutMs);
    }

    /** True when this instance is configured to call publiclink-app at all. */
    public boolean configured() {
        return serviceId != null && !serviceId.isBlank()
                && serviceKey != null && !serviceKey.isBlank();
    }

    /** Delivers one moderation event. Never throws; the outbox decides retries. */
    public DeliveryResult deliver(String payloadJson) {
        if (!configured()) {
            return new DeliveryResult(false, "SERVICE_CREDENTIALS_MISSING");
        }
        try {
            webClient.post()
                    .uri("/publiclink/internal/v1/news-moderation/deliver")
                    .header(SERVICE_ID_HEADER, serviceId)
                    .header(SERVICE_KEY_HEADER, serviceKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payloadJson == null ? "{}" : payloadJson)
                    .retrieve()
                    .toBodilessEntity()
                    .block(timeout);
            return new DeliveryResult(true, null);
        } catch (RuntimeException e) {
            log.warn("Moderation delivery failed: {}", e.getMessage());
            return new DeliveryResult(false, e.getMessage());
        }
    }

    /**
     * Delivery receipts of up to 100 requests. An unreachable receiver yields
     * an empty map, which the caller renders as UNKNOWN — never as success.
     */
    public Map<String, DeliveryReceipt> statuses(List<String> requestUuids) {
        if (requestUuids == null || requestUuids.isEmpty() || !configured()) {
            return Map.of();
        }
        try {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> body = webClient.post()
                    .uri("/publiclink/internal/v1/news-moderation/delivery-status")
                    .header(SERVICE_ID_HEADER, serviceId)
                    .header(SERVICE_KEY_HEADER, serviceKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(requestUuids)
                    .retrieve()
                    .bodyToMono(List.class)
                    .block(timeout);
            Map<String, DeliveryReceipt> byUuid = new HashMap<>();
            if (body != null) {
                for (Map<String, Object> row : body) {
                    Object uuid = row.get("requestUuid");
                    if (uuid == null) {
                        continue;
                    }
                    Object status = row.get("status");
                    Object attempts = row.get("attempts");
                    byUuid.put(String.valueOf(uuid), new DeliveryReceipt(
                            status == null ? "UNKNOWN" : String.valueOf(status),
                            attempts instanceof Number number ? number.intValue() : 0));
                }
            }
            return byUuid;
        } catch (RuntimeException e) {
            log.warn("Delivery status lookup failed: {}", e.getMessage());
            return Map.of();
        }
    }

    public record DeliveryResult(boolean ok, String error) {
    }

    public record DeliveryReceipt(String status, int attempts) {
    }
}
