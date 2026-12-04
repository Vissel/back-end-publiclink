package com.qrpublic.apartment.service;

import com.qrpublic.apartment.adapter.authentication.request.FindUserRequest;
import com.qrpublic.apartment.adapter.authentication.response.FindUserResponse;
import com.qrpublic.apartment.adapter.security.Role;
import com.qrpublic.apartment.integration.OperatedUserClient;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads the roles of the signed-in caller from the account service, which owns
 * the role set the gateway puts into the JWT. The local publiclink user row
 * only carries a business type and is not authoritative for access decisions.
 *
 * <p>
 * One rule lives here: an admin acts for any seller. Every seller-scoped check
 * therefore compares the caller with the page owner first - the common case,
 * and free - and only asks for the role when that comparison fails, so a
 * seller's own page never pays for a remote call. Results are cached for a few
 * minutes because a management screen asks on every interaction.
 *
 * <p>
 * A failed lookup answers {@code false}: an unreachable account service must
 * never widen access, and it must not break the owner's page either. Callers
 * run inside {@code Mono.fromCallable} on the bounded-elastic scheduler, the
 * same blocking context the other account-service reads use.
 */
@Slf4j
@Service
public class CallerRoleService {

    private static final Duration REMOTE_TIMEOUT = Duration.ofSeconds(5);
    private static final long CACHE_TTL_MILLIS = 5 * 60 * 1000L;

    @Autowired
    private OperatedUserClient operatedUserClient;

    private final Map<String, CachedRole> cache = new ConcurrentHashMap<>();

    /** True when the caller holds the admin role. */
    public boolean isAdmin(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        String key = username.trim();
        long now = System.currentTimeMillis();
        CachedRole cached = cache.get(key);
        if (cached != null && cached.expiresAt() > now) {
            return cached.admin();
        }
        boolean admin = resolveAdmin(key);
        cache.put(key, new CachedRole(admin, now + CACHE_TTL_MILLIS));
        return admin;
    }

    /**
     * The question every seller-scoped endpoint asks: is this caller the page
     * owner, or an admin acting for them? A blank caller is neither.
     */
    public boolean isOwnerOrAdmin(String callerUsername, String ownerUsername) {
        if (callerUsername == null || callerUsername.isBlank()) {
            return false;
        }
        String caller = callerUsername.trim();
        if (ownerUsername != null && caller.equals(ownerUsername.trim())) {
            return true;
        }
        return isAdmin(caller);
    }

    /**
     * Drops one cached verdict. The admin user-management screen calls this after
     * it
     * grants or revokes a role, so the acting admin's next request in the same five
     * minute window sees the change instead of continuing to be treated as (or not
     * as) an administrator according to the old answer.
     */
    public void evict(String username) {
        if (username != null && !username.isBlank()) {
            cache.remove(username.trim());
        }
    }

    private boolean resolveAdmin(String username) {
        try {
            FindUserResponse user = operatedUserClient
                    .findUserByUsername(new FindUserRequest(username))
                    .block(REMOTE_TIMEOUT);
            if (user == null) {
                return false;
            }
            // An account can now be an administrator through a SECONDARY role, so
            // the whole set is consulted. Falling back to the single value only when
            // no list arrived keeps an un-upgraded account service working.
            List<String> held = user.getRoles() != null && !user.getRoles().isEmpty()
                    ? user.getRoles()
                    : List.of(StringUtils.defaultString(user.getRole()));
            return Role.grantsAny(held, Role.ADMIN, Role.BADMINTON_ADMIN);
        } catch (Exception e) {
            log.warn("Could not read the role of [{}], treating the caller as a non-admin: {}",
                    username, e.getMessage());
            return false;
        }
    }

    private record CachedRole(boolean admin, long expiresAt) {
    }
}
