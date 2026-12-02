package com.qrpublic.apartment.repository;

import com.qrpublic.apartment.entity.PushSubscription;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PushSubscriptionRepository extends JpaRepository<PushSubscription, Long> {

    Optional<PushSubscription> findByEndpoint(String endpoint);

    /**
     * The browsers that should hear about a notification: one lookup for the
     * whole recipient list, so a fan-out never turns into a query per username.
     */
    List<PushSubscription> findByUsernameInOrderByIdAsc(Collection<String> usernames);
}
