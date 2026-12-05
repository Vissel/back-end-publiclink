package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.domain.news.NewsModerationDeliveryDomain;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Service-to-service receiving end of the news moderation fan-out.
 *
 * <p>
 * news-app owns the request and the deadline; publiclink-app owns the poster's
 * business row (and therefore the only trustworthy email address), the
 * notification table and the mail sender. This controller is the seam: news-app
 * hands over one payload and gets back a receipt it can show on its management
 * page.
 *
 * <p>
 * Authorisation is a per-caller shared secret, not a user token, because there
 * is
 * no user behind the call. A missing configured secret fails CLOSED, so a
 * misconfigured deployment refuses deliveries instead of accepting anonymous
 * ones. The gateway denies {@code /publiclink/internal/**} outright; the real
 * caller reaches this port directly on the protected network.
 */
@Slf4j
@RestController
@RequestMapping("/internal/v1/news-moderation")
public class NewsModerationInternalController {

    private static final String SERVICE_ID_HEADER = "X-Service-ID";
    private static final String SERVICE_KEY_HEADER = "X-Service-Key";
    private static final int MAX_BATCH = 100;

    @Autowired
    private NewsModerationDeliveryDomain deliveryDomain;

    @Value("${publiclink.internal-service-key:}")
    private String serviceKey;

    /** Delivers one moderation ask to its poster across all channels. */
    @PostMapping("/deliver")
    public ResponseEntity<Map<String, Object>> deliver(
            @RequestHeader(value = SERVICE_ID_HEADER, required = false) String serviceId,
            @RequestHeader(value = SERVICE_KEY_HEADER, required = false) String providedKey,
            @RequestBody(required = false) Map<String, Object> payload) {
        if (!serviceAuthorised(providedKey)) {
            return ResponseEntity.status(403).build();
        }
        if (payload == null || payload.isEmpty()) {
            return ResponseEntity.badRequest().build();
        }
        try {
            return ResponseEntity.ok(toMap(deliveryDomain.deliver(payload)));
        } catch (IllegalArgumentException e) {
            // A malformed payload is the caller's bug; 422 keeps it distinct from
            // "the delivery failed", which the outbox should retry.
            log.warn("Rejected moderation delivery payload: {}", e.getMessage());
            return ResponseEntity.unprocessableEntity().build();
        }
    }

    /** Receipts of up to 100 requests, for the admin management page. */
    @PostMapping("/delivery-status")
    public ResponseEntity<List<Map<String, Object>>> deliveryStatus(
            @RequestHeader(value = SERVICE_ID_HEADER, required = false) String serviceId,
            @RequestHeader(value = SERVICE_KEY_HEADER, required = false) String providedKey,
            @RequestBody(required = false) List<String> requestUuids) {
        if (!serviceAuthorised(providedKey)) {
            return ResponseEntity.status(403).build();
        }
        if (requestUuids == null || requestUuids.isEmpty()) {
            return ResponseEntity.ok(List.of());
        }
        if (requestUuids.size() > MAX_BATCH) {
            return ResponseEntity.badRequest().build();
        }
        List<Map<String, Object>> receipts = new ArrayList<>();
        for (NewsModerationDeliveryDomain.DeliveryReceipt receipt : deliveryDomain.receipts(requestUuids)) {
            receipts.add(toMap(receipt));
        }
        return ResponseEntity.ok(receipts);
    }

    private static Map<String, Object> toMap(NewsModerationDeliveryDomain.DeliveryReceipt receipt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requestUuid", receipt.requestUuid());
        body.put("status", receipt.status());
        body.put("attempts", receipt.attempts());
        body.put("notificationStatus", receipt.notificationStatus());
        body.put("chatStatus", receipt.chatStatus());
        body.put("emailStatus", receipt.emailStatus());
        return body;
    }

    private boolean serviceAuthorised(String providedKey) {
        if (serviceKey == null || serviceKey.isBlank()) {
            log.warn("Rejecting internal call: publiclink.internal-service-key is not configured");
            return false;
        }
        if (providedKey == null || providedKey.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(serviceKey.getBytes(StandardCharsets.UTF_8),
                providedKey.getBytes(StandardCharsets.UTF_8));
    }
}
