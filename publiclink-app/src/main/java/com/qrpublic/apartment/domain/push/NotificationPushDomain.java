package com.qrpublic.apartment.domain.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.qrpublic.apartment.core.model.PushSubscriptionModel;
import com.qrpublic.apartment.core.service.CorePushService;
import com.qrpublic.apartment.exception.ApplicationException;
import lombok.extern.slf4j.Slf4j;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import org.apache.http.HttpResponse;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.Security;
import java.util.Collection;
import java.util.List;

/**
 * Browser push for the notification bell: the channel that still reaches an
 * administrator who closed the tab, which the 60s bell poll cannot.
 *
 * Mirrors chat-app's AdminPushDomain deliberately. The two services keep
 * separate subscription tables and fan out independently, but they MUST share
 * one VAPID key pair: a browser holds a single push subscription per service
 * worker and that subscription is bound to the key it was created with, so a
 * second sender using its own key is rejected with 403.
 *
 * Push is a best-effort extra. The notification row is always the source of
 * truth, and every failure here is logged and swallowed so a dead push service
 * can never break the flow that produced the notification.
 */
@Slf4j
@Component
public class NotificationPushDomain {

    /** Push services reject payloads over 4 KB, and a preview never needs that. */
    private static final int BODY_LIMIT = 200;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private CorePushService corePushService;

    /**
     * The same pair chat-app signs with. VAPID_* is the neutral name; the
     * CHAT_VAPID_* fallback keeps an already-configured server working without
     * renaming anything in its EnvironmentFile.
     */
    @Value("${push.vapid.public-key:}")
    private String vapidPublicKey;

    @Value("${push.vapid.private-key:}")
    private String vapidPrivateKey;

    @Value("${push.vapid.subject:mailto:admin@share-link.top}")
    private String vapidSubject;

    /** How long a push service keeps the message when no browser is reachable. */
    @Value("${push.ttl-seconds:3600}")
    private int pushTtlSeconds;

    /** Where a click lands. The bell lives in the header of every page. */
    @Value("${push.default-url:/}")
    private String defaultUrl;

    /** Built on first use: an unconfigured server must still boot and notify. */
    private volatile PushService pushService;

    /** Sticky: a key pair that failed to build stays failed for this process. */
    private volatile boolean pushKeysUnusable;

    /**
     * Whether push can actually be delivered.
     * <p>
     * Two non-blank strings are not enough. Pushing needs a usable P-256 pair,
     * and a swapped, truncated or otherwise invalid pair throws when the client
     * is built. Reporting "configured" from the strings alone handed the browser
     * a key this server could never sign for; the browser then refused the
     * subscription with InvalidAccessError and the console blamed the browser.
     */
    public boolean isConfigured() {
        if (!notBlank(vapidPublicKey) || !notBlank(vapidPrivateKey)) {
            return false;
        }
        return pushService() != null;
    }

    public String getPublicKey() {
        return vapidPublicKey;
    }

    /**
     * Stores a subscription. The endpoint is validated because it is a URL this
     * server will POST to with a signed request: restricting it to https (plus
     * plain http for a local browser test) keeps the service from being turned
     * into an arbitrary request relay.
     */
    public PushSubscriptionModel subscribe(String username, String endpoint, String p256dh, String auth) {
        if (!isUsableEndpoint(endpoint)) {
            throw new ApplicationException("Push endpoint must be an https URL.", 400);
        }
        if (!notBlank(p256dh) || !notBlank(auth)) {
            throw new ApplicationException("Push subscription keys are required.", 400);
        }
        PushSubscriptionModel saved = corePushService.upsert(username, endpoint.trim(), p256dh, auth);
        log.info("Push subscription stored for {}", username);
        return saved;
    }

    public void unsubscribe(String endpoint) {
        if (!notBlank(endpoint)) {
            return;
        }
        corePushService.removeByEndpoint(endpoint.trim());
    }

    /**
     * Fire-and-forget fan-out to the browsers of exactly these recipients.
     * Never on the caller's thread: a push service can take seconds, and the
     * caller is usually inside a request that has already done its job.
     */
    public void notifyRecipients(Collection<String> usernames, String title, String body, Long notificationId) {
        if (!isConfigured() || usernames == null || usernames.isEmpty()) {
            return;
        }
        // Copied: the caller's list may be a lazy view over a collection that
        // goes out of scope before this runs.
        List<String> recipients = List.copyOf(usernames);
        Mono.fromRunnable(() -> doNotify(recipients, title, body, notificationId))
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(null, error -> log.warn("Push fan-out failed: {}", error.getMessage()));
    }

    private void doNotify(List<String> recipients, String title, String body, Long notificationId) {
        List<PushSubscriptionModel> subscriptions = corePushService.listByUsernames(recipients);
        if (subscriptions.isEmpty()) {
            return;
        }
        PushService service = pushService();
        if (service == null) {
            return;
        }
        String payload = buildPayload(title, body, notificationId);
        for (PushSubscriptionModel subscription : subscriptions) {
            send(service, subscription, payload);
        }
    }

    private void send(PushService service, PushSubscriptionModel subscription, String payload) {
        try {
            Notification notification = new Notification(subscription.getEndpoint(),
                    subscription.getP256dh(), subscription.getAuth(),
                    payload.getBytes(StandardCharsets.UTF_8), pushTtlSeconds);
            HttpResponse response = service.send(notification);
            int status = response.getStatusLine().getStatusCode();
            if (status == 404 || status == 410) {
                // Gone or unsubscribed: keeping the row only slows every later send.
                corePushService.removeByEndpoint(subscription.getEndpoint());
                log.info("Dropped expired push subscription for {}", subscription.getUsername());
            } else if (status < 400) {
                corePushService.touch(subscription.getEndpoint());
            } else {
                log.warn("Push answered {} for {}", status, subscription.getUsername());
            }
        } catch (Exception e) {
            // One dead subscription must not stop the others.
            log.warn("Push failed for {}: {}", subscription.getUsername(), e.getMessage());
        }
    }

    private String buildPayload(String title, String body, Long notificationId) {
        // kind/url/tag are the contract with public/push-sw.js. A distinct tag
        // per notification lets two of them stack instead of one swallowing the
        // other; the bell keeps the full history either way.
        PushPayload payload = new PushPayload("notification",
                notBlank(title) ? title : "Public Link",
                preview(body),
                defaultUrl,
                notificationId == null ? "notification" : "notification-" + notificationId);
        try {
            return MAPPER.writeValueAsString(payload);
        } catch (Exception e) {
            log.error("Unable to serialise push payload: {}", e.getMessage());
            return "{\"kind\":\"notification\",\"title\":\"Public Link\",\"body\":\"New notification\",\"url\":\"/\"}";
        }
    }

    private PushService pushService() {
        PushService local = pushService;
        if (local != null) {
            return local;
        }
        if (pushKeysUnusable) {
            return null;
        }
        synchronized (this) {
            if (pushService == null && !pushKeysUnusable) {
                try {
                    ensureBouncyCastle();
                    pushService = new PushService(vapidPublicKey, vapidPrivateKey, vapidSubject);
                } catch (Exception e) {
                    // Remembered so a broken pair is logged once instead of on
                    // every notification the fan-out is asked about.
                    pushKeysUnusable = true;
                    log.error("Push keys are unusable, browser push disabled: {}", e.getMessage());
                    return null;
                }
            }
            return pushService;
        }
    }

    /**
     * web-push loads its keys through the BouncyCastle provider but never
     * registers it - only its command line tool does - so without this every
     * PushService construction dies with NoSuchProviderException and push
     * silently never sends. Registering is JVM-wide, hence the name check.
     */
    private static void ensureBouncyCastle() {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) != null) {
            return;
        }
        synchronized (NotificationPushDomain.class) {
            if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
                Security.addProvider(new BouncyCastleProvider());
            }
        }
    }

    private static boolean isUsableEndpoint(String endpoint) {
        if (!notBlank(endpoint)) {
            return false;
        }
        try {
            URI uri = URI.create(endpoint.trim());
            String scheme = uri.getScheme();
            return "https".equals(scheme)
                    || ("http".equals(scheme)
                            && ("localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost())));
        } catch (Exception e) {
            return false;
        }
    }

    private static String preview(String content) {
        if (content == null) {
            return "";
        }
        String flat = content.replaceAll("\\s+", " ").trim();
        return flat.length() > BODY_LIMIT ? flat.substring(0, BODY_LIMIT) + "…" : flat;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * Shape the service worker reads; keep the field names in sync with
     * public/push-sw.js.
     */
    private record PushPayload(String kind, String title, String body, String url, String tag) {
    }
}
