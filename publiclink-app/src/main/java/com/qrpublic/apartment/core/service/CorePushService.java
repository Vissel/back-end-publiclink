package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.core.model.PushSubscriptionModel;
import com.qrpublic.apartment.entity.PushSubscription;
import com.qrpublic.apartment.repository.PushSubscriptionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Core layer for browser push subscriptions: the only place that touches the
 * entity. {@code NotificationPushDomain} fans out through here and never sees
 * a JPA type.
 */
@Slf4j
@Service
public class CorePushService {

    @Autowired
    private PushSubscriptionRepository pushSubscriptionRepository;

    /**
     * Register or refresh a subscription. Keyed on the endpoint, which the
     * browser keeps while it rotates the two keys, so repeated subscribes from
     * the same window converge on one row. Re-subscribing under a different
     * username moves the row rather than duplicating it.
     */
    @Transactional
    public PushSubscriptionModel upsert(String username, String endpoint, String p256dh, String auth) {
        PushSubscription subscription = pushSubscriptionRepository.findByEndpoint(endpoint)
                .orElseGet(PushSubscription::new);
        boolean fresh = subscription.getId() == null;
        subscription.setUsername(username);
        subscription.setEndpoint(endpoint);
        subscription.setP256dh(p256dh);
        subscription.setAuth(auth);
        if (fresh) {
            // created_at is NOT NULL in the schema and Hibernate sends an explicit
            // null for an unset field, so the column default never applies.
            subscription.setCreatedAt(Timestamp.from(Instant.now()));
        }
        return toModel(pushSubscriptionRepository.save(subscription));
    }

    /**
     * Every browser registered to any of these recipients. One query for the
     * whole list: a notification addressed to five admins must not cost five
     * round trips.
     */
    @Transactional(readOnly = true)
    public List<PushSubscriptionModel> listByUsernames(Collection<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            return List.of();
        }
        return pushSubscriptionRepository.findByUsernameInOrderByIdAsc(usernames).stream()
                .map(this::toModel)
                .toList();
    }

    /** A push service answered 404/410: the subscription is gone for good. */
    @Transactional
    public void removeByEndpoint(String endpoint) {
        pushSubscriptionRepository.findByEndpoint(endpoint).ifPresent(pushSubscriptionRepository::delete);
    }

    /** Records the last delivery the push service actually accepted. */
    @Transactional
    public void touch(String endpoint) {
        Optional<PushSubscription> found = pushSubscriptionRepository.findByEndpoint(endpoint);
        if (found.isEmpty()) {
            return;
        }
        PushSubscription subscription = found.get();
        subscription.setLastSeenAt(Timestamp.from(Instant.now()));
        pushSubscriptionRepository.save(subscription);
    }

    private PushSubscriptionModel toModel(PushSubscription subscription) {
        return PushSubscriptionModel.builder()
                .id(subscription.getId())
                .username(subscription.getUsername())
                .endpoint(subscription.getEndpoint())
                .p256dh(subscription.getP256dh())
                .auth(subscription.getAuth())
                .lastSeenAt(subscription.getLastSeenAt())
                .build();
    }
}
