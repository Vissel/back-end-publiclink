package com.qrpublic.apartment.user.service;

import com.qrpublic.apartment.adapter.security.Role;
import com.qrpublic.apartment.user.entity.UserEntity;
import com.qrpublic.apartment.user.entity.UserRoleEntity;
import com.qrpublic.apartment.user.exception.AccountGuardException;
import com.qrpublic.apartment.user.repository.UserRoleRepository;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The only place a role is written.
 *
 * <p>
 * An account holds a SET of roles in {@code user_role_tbl}, and one of them is
 * mirrored into {@code user_tbl.role} as the primary role. The mirror exists
 * because that column already has readers that must keep working unchanged: the
 * JWT {@code role} claim takes {@code roles.get(0)}, {@code CallerRoleService}
 * compares the single value, and several provisioning flows write
 * {@code UserType.SELLER.name()} into it. So the join table is authoritative
 * for
 * what an account CAN do, and the column only says what an account IS for
 * routing.
 *
 * <p>
 * Two rules make the two stores safe to read side by side:
 * <ul>
 * <li>a grant or a revoke touches exactly one membership and nothing else, so
 * adding WRITER to a seller can never lose SELLER, and revoking WRITER can
 * never
 * lose SELLER either;</li>
 * <li>{@link #rolesOf} returns the primary role verbatim at the head even when
 * it
 * is not a recognised value. Stored rows have drifted ({@code Seller},
 * {@code Badminton_Admin} casing), and the gateway turns an EMPTY role list
 * into
 * an anonymous request - silently dropping an unrecognised primary role would
 * lock
 * that person out of the whole product.</li>
 * </ul>
 *
 * <p>
 * Every method here assumes it runs inside the caller's transaction; the revoke
 * paths read and delete join rows and must not be able to half-apply.
 */
@Slf4j
@Service
public class AccountRoleService {

    /** A role change that would leave nobody able to administer the workspace. */
    private static final int CODE_LAST_ADMIN = 409;

    /** A change the caller is not allowed to make to their own account. */
    private static final int CODE_SELF_GUARD = 403;

    @Autowired
    private UserRoleRepository roleRepository;

    /**
     * Every authority the account holds, primary role first.
     *
     * @param userId      the {@code user_tbl.user_id} whose grants are wanted
     * @param primaryRole the legacy {@code user_tbl.role} value, verbatim
     */
    public List<String> rolesOf(String userId, String primaryRole) {
        return combineRoles(StringUtils.isBlank(userId) ? List.of() : roleRepository.findByUserId(userId),
                primaryRole);
    }

    /**
     * Builds the ordered role list from grants the caller already fetched, which is
     * how a page of accounts gets its roles in one query instead of one each.
     */
    public List<String> combineRoles(Collection<UserRoleEntity> grants, String primaryRole) {
        LinkedHashSet<String> roles = new LinkedHashSet<>();
        if (StringUtils.isNotBlank(primaryRole)) {
            roles.add(primaryRole.trim());
        }
        for (UserRoleEntity grant : grants) {
            if (StringUtils.isNotBlank(grant.getRole())) {
                roles.add(grant.getRole().trim());
            }
        }
        return new ArrayList<>(roles);
    }

    /**
     * Records the initial primary role of a freshly provisioned account in the
     * join table.
     *
     * <p>
     * Additive on purpose. This is called from the create paths, where there is
     * nothing to lose, and deliberately NOT from a profile update or a password
     * reset: an admin revoked WRITER from somebody, and a later setup-link
     * redemption must not silently hand it back.
     */
    public void mirrorPrimaryRole(String userId, String role, String grantedBy) {
        Optional<Role> known = Role.fromAuthority(role);
        if (StringUtils.isBlank(userId) || known.isEmpty()) {
            // An unrecognised role still works as the legacy primary value; it
            // simply has no join row, so it cannot be revoked independently.
            return;
        }
        grantQuietly(userId, known.get().getAuthority(), grantedBy);
    }

    /**
     * Grant one role. Re-granting what the account already holds succeeds as a
     * no-op, which is what makes a double click or a replayed request harmless.
     *
     * @return the account's full role list after the change
     */
    public List<String> grant(UserEntity account, String rawRole, String actor) {
        Role role = requireKnown(rawRole);
        List<String> before = rolesOf(account.getUserId(), account.getRole());
        grantQuietly(account.getUserId(), role.getAuthority(), actor);

        // Reported from the set already read rather than re-queried: the row was
        // written moments ago in this same transaction, and a second read would
        // order it by whatever the database decided rather than by the primary-role
        // first rule every reader depends on.
        LinkedHashSet<String> after = new LinkedHashSet<>(before);
        after.add(role.getAuthority());

        log.info("Role audit | actor={} target={} grant={}", actor, account.getUsername(), role.getAuthority());
        return new ArrayList<>(after);
    }

    /**
     * Revoke one role, leaving every other grant exactly as it was.
     *
     * <p>
     * Refused, rather than silently allowed, when it would strand the workspace or
     * the caller: an account cannot be left with no roles at all (the gateway turns
     * an empty authority list into an anonymous request), an admin cannot remove
     * their own admin role, and the last active administrator cannot be stripped.
     *
     * <p>
     * Revoking a role the account does not hold succeeds as a no-op.
     *
     * @return the account's full role list after the change
     */
    public List<String> revoke(UserEntity account, String rawRole, String actor) {
        Role role = requireKnown(rawRole);
        String authority = role.getAuthority();

        List<String> current = rolesOf(account.getUserId(), account.getRole());
        List<String> remaining = current.stream()
                .filter(existing -> !sameAuthority(existing, authority))
                .toList();

        if (remaining.size() == current.size()) {
            return current; // not held: nothing to do
        }
        if (remaining.isEmpty()) {
            throw new AccountGuardException(400,
                    "This is the account's only role. Grant it another role first - an account with no role at all cannot sign in.");
        }
        if (isAdminRole(role) && isSelf(account, actor)) {
            throw new AccountGuardException(CODE_SELF_GUARD,
                    "You cannot revoke your own administrator role.");
        }
        if (isAdminRole(role)) {
            assertAdminRemains(account, "revoke a role from");
        }

        deleteGrant(account.getUserId(), authority);

        // The column must stay a member of the set: leaving a revoked value behind
        // would keep granting the old role to every single-value reader.
        String newPrimary = account.getRole();
        if (sameAuthority(account.getRole(), authority)) {
            newPrimary = Role.highestPrecedence(remaining)
                    .map(Role::getAuthority)
                    // Nothing recognised remains, so keep a surviving raw value
                    // rather than writing null back over a working account.
                    .orElseGet(remaining::getFirst);
            account.setRole(newPrimary);
        }

        // Reported from the set already computed: the deleted row can still be
        // readable from the persistence context, and rolesOf() would re-add it.
        LinkedHashSet<String> after = new LinkedHashSet<>();
        after.add(newPrimary);
        after.addAll(remaining);

        log.info("Role audit | actor={} target={} revoke={} remaining={}", actor, account.getUsername(),
                authority, after);
        return new ArrayList<>(after);
    }

    /**
     * Refuse a change that would leave no active administrator able to reach the
     * admin namespace. Answers from both role stores, so a row whose admin came
     * only from the legacy column is still counted.
     *
     * <p>
     * Shared by revoke, deactivate and remove, because all three end the same way:
     * a workspace nobody can administer, with no supported way back in.
     *
     * @param action what the caller is trying to do, for the refusal message
     */
    public void assertAdminRemains(UserEntity account, String action) {
        if (!holdsAdminRole(account)) {
            return;
        }
        List<String> adminAuthorities = List.of(Role.ADMIN.getAuthority(), Role.BADMINTON_ADMIN.getAuthority());
        if (roleRepository.countActiveHoldingAny(adminAuthorities, account.getUserId()) == 0) {
            throw new AccountGuardException(CODE_LAST_ADMIN,
                    "Cannot " + action + " the last active administrator. Promote another account first.");
        }
    }

    /** Refuse an admin acting on their own account where that would strand them. */
    public void assertNotSelf(UserEntity account, String actor, String action) {
        if (isSelf(account, actor)) {
            throw new AccountGuardException(CODE_SELF_GUARD,
                    "You cannot " + action + " your own account.");
        }
    }

    /** True when the account holds an admin authority anywhere in its role set. */
    public boolean holdsAdminRole(UserEntity account) {
        return Role.grantsAny(rolesOf(account.getUserId(), account.getRole()),
                Role.ADMIN, Role.BADMINTON_ADMIN);
    }

    /** Every grant for the account disappears with the account itself. */
    public void deleteAllFor(String userId) {
        if (StringUtils.isNotBlank(userId)) {
            roleRepository.deleteByUserId(userId);
        }
    }

    public List<UserRoleEntity> grantsOf(String userId) {
        return StringUtils.isBlank(userId) ? List.of() : roleRepository.findByUserId(userId);
    }

    public List<UserRoleEntity> grantsOf(Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return roleRepository.findByUserIdIn(userIds);
    }

    private void grantQuietly(String userId, String authority, String actor) {
        if (roleRepository.existsByUserIdAndRole(userId, authority)) {
            return;
        }
        try {
            roleRepository.save(new UserRoleEntity(userId, authority, shortActor(actor)));
        } catch (RuntimeException e) {
            // The unique key makes a concurrent duplicate grant harmless; anything
            // else is a real failure the caller must see.
            if (roleRepository.existsByUserIdAndRole(userId, authority)) {
                log.debug("Concurrent grant of {} to {} already present", authority, userId);
                return;
            }
            throw e;
        }
    }

    private void deleteGrant(String userId, String authority) {
        for (UserRoleEntity grant : roleRepository.findByUserId(userId)) {
            if (sameAuthority(grant.getRole(), authority)) {
                roleRepository.delete(grant);
            }
        }
    }

    private Role requireKnown(String rawRole) {
        return Role.fromAuthority(rawRole)
                .orElseThrow(() -> new AccountGuardException(400,
                        "Unknown role: " + StringUtils.defaultString(rawRole, "(blank)")
                                + ". Grantable roles are " + Role.allAuthorities() + "."));
    }

    private static boolean isAdminRole(Role role) {
        return role == Role.ADMIN || role == Role.BADMINTON_ADMIN;
    }

    private static boolean isSelf(UserEntity account, String actor) {
        return StringUtils.isNotBlank(actor) && actor.trim().equalsIgnoreCase(account.getUsername());
    }

    private static boolean sameAuthority(String left, String right) {
        return left != null && right != null && left.trim().toLowerCase(Locale.ROOT)
                .equals(right.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * {@code granted_by} is an audit column, not a identity check: keep it bounded.
     */
    private static String shortActor(String actor) {
        if (StringUtils.isBlank(actor)) {
            return null;
        }
        String trimmed = actor.trim();
        return trimmed.length() <= 64 ? trimmed : trimmed.substring(0, 64);
    }
}
