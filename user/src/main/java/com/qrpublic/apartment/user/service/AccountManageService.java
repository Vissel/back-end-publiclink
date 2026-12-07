package com.qrpublic.apartment.user.service;

import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.request.AccountListRequest;
import com.qrpublic.apartment.adapter.user.request.AccountRemoveRequest;
import com.qrpublic.apartment.adapter.user.request.AccountStatusRequest;
import com.qrpublic.apartment.adapter.user.request.AccountUpdateRequest;
import com.qrpublic.apartment.adapter.user.request.RoleChangeRequest;
import com.qrpublic.apartment.adapter.user.response.AccountDTO;
import com.qrpublic.apartment.adapter.user.response.AccountPageResponse;
import com.qrpublic.apartment.adapter.user.response.AccountRemoveResponse;
import com.qrpublic.apartment.user.entity.UserEntity;
import com.qrpublic.apartment.user.entity.UserRoleEntity;
import com.qrpublic.apartment.user.exception.AccountGuardException;
import com.qrpublic.apartment.user.repository.UserEntityRepository;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Account administration for the admin user-management screen: search, role
 * grants, activation, profile edit and removal.
 *
 * <p>
 * This is the account service's own view of an account - username, display
 * name,
 * the full role set, whether it may sign in. Anything from the business
 * database
 * (email, seller/buyer type, plan state) is deliberately absent: this service
 * does
 * not own those rows, and the caller that does joins them in.
 *
 * <p>
 * Every mutation runs in one transaction and every refusal arrives as a
 * {@link Result} carrying a status code, so a server-to-server caller can tell
 * a
 * business refusal from a transport failure. Unexpected errors are caught and
 * reported rather than propagated, matching how
 * {@code UserServiceImpl.createUserAuth} already behaves: a half-applied role
 * change must never be reported as success.
 */
@Slf4j
@Service
public class AccountManageService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 200;

    @Autowired
    private UserEntityRepository userEntityRepository;

    @Autowired
    private AccountRoleService accountRoleService;

    private final TransactionTemplate transactionTemplate;

    public AccountManageService(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
    }

    /**
     * One page of accounts with their complete role sets.
     *
     * <p>
     * The role filter matches membership, so WRITER finds a seller who was granted
     * writer. Roles arrive in a single batched query grouped by account, never one
     * per row.
     */
    public Result<AccountPageResponse> list(AccountListRequest request) {
        if (request == null) {
            return Result.error(400, "A list request is required");
        }
        int page = Math.max(0, request.getPage());
        int size = request.getSize() > 0 ? Math.min(request.getSize(), MAX_PAGE_SIZE) : DEFAULT_PAGE_SIZE;
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "username"));

        try {
            Collection<String> usernames = emptyToNull(request.getUsernames());
            boolean literal = request.isLiteralSearch();
            Page<UserEntity> found = userEntityRepository.searchAccounts(
                    containsPattern(request.getUsername(), literal),
                    containsPattern(request.getName(), literal),
                    activeFilter(request.getActive()),
                    blankToNull(request.getRole()),
                    usernames,
                    pageable);

            List<UserEntity> rows = found.getContent();
            Map<String, List<UserRoleEntity>> grantsByUser = accountRoleService
                    .grantsOf(rows.stream().map(UserEntity::getUserId).collect(Collectors.toSet())).stream()
                    .collect(Collectors.groupingBy(UserRoleEntity::getUserId));

            AccountPageResponse response = new AccountPageResponse();
            response.setTotal((int) found.getTotalElements());
            response.setListAccount(rows.stream()
                    .map(row -> toDTO(row, accountRoleService.combineRoles(
                            grantsByUser.getOrDefault(row.getUserId(), List.of()), row.getRole())))
                    .toList());
            return Result.success(response);
        } catch (RuntimeException e) {
            log.error("Account search failed", e);
            return Result.error(500, "The account list could not be read. Please try again.");
        }
    }

    /** Grant one role, leaving every other grant untouched. */
    public Result<AccountDTO> addRole(RoleChangeRequest request) {
        Result<AccountDTO> invalid = requireActorAndTarget(request == null ? null : request.getActor(),
                request == null ? null : request.getUserName(), "grant a role");
        if (invalid != null) {
            return invalid;
        }
        return mutate("addRole", request.getUserName(), account -> {
            List<String> roles = accountRoleService.grant(account, request.getRole(), request.getActor());
            userEntityRepository.save(account);
            return toDTO(account, roles);
        });
    }

    /** Revoke one role, leaving every other grant untouched. */
    public Result<AccountDTO> revokeRole(RoleChangeRequest request) {
        Result<AccountDTO> invalid = requireActorAndTarget(request == null ? null : request.getActor(),
                request == null ? null : request.getUserName(), "revoke a role");
        if (invalid != null) {
            return invalid;
        }
        return mutate("revokeRole", request.getUserName(), account -> {
            List<String> roles = accountRoleService.revoke(account, request.getRole(), request.getActor());
            // Persists a primary role that was itself revoked.
            userEntityRepository.save(account);
            return toDTO(account, roles);
        });
    }

    /**
     * Activate or deactivate. Nothing else moves: the password hash, the
     * must-change-password flag and all roles stay as they were, so reactivating
     * returns the account holder to exactly where they were.
     */
    public Result<AccountDTO> setActive(AccountStatusRequest request) {
        if (request == null || request.getActive() == null) {
            return Result.error(400, "The active flag is required");
        }
        Result<AccountDTO> invalid = requireActorAndTarget(request.getActor(), request.getUserName(),
                "change an account status");
        if (invalid != null) {
            return invalid;
        }
        boolean activate = Boolean.TRUE.equals(request.getActive());
        return mutate("setActive", request.getUserName(), account -> {
            if (!activate) {
                accountRoleService.assertNotSelf(account, request.getActor(), "deactivate");
                accountRoleService.assertAdminRemains(account, "deactivate");
            }
            account.setIsActive(activate);
            userEntityRepository.save(account);
            log.info("Status audit | actor={} target={} active={}", request.getActor(), account.getUsername(),
                    activate);
            return toDTO(account, accountRoleService.rolesOf(account.getUserId(), account.getRole()));
        });
    }

    /**
     * Edit the display name. Role, status and credentials each have their own
     * guarded operation, so a profile edit can never change one implicitly - which
     * is exactly what the old general-purpose update used to do by writing
     * {@code isActive = true} on every save.
     */
    public Result<AccountDTO> update(AccountUpdateRequest request) {
        Result<AccountDTO> invalid = requireActorAndTarget(request == null ? null : request.getActor(),
                request == null ? null : request.getUserName(), "edit an account");
        if (invalid != null) {
            return invalid;
        }
        String fullName = StringUtils.trimToNull(request.getFullName());
        if (fullName != null && fullName.length() > 100) {
            return Result.error(400, "Name must be at most 100 characters");
        }
        return mutate("update", request.getUserName(), account -> {
            if (fullName != null) {
                account.setFullName(fullName);
            }
            userEntityRepository.save(account);
            log.info("Profile audit | actor={} target={}", request.getActor(), account.getUsername());
            return toDTO(account, accountRoleService.rolesOf(account.getUserId(), account.getRole()));
        });
    }

    /**
     * Delete the sign-in identity. The business row in the other database stays
     * where it is, because sale history points at it; the account simply stops
     * being able to authenticate.
     */
    public Result<AccountRemoveResponse> remove(AccountRemoveRequest request) {
        Result<AccountRemoveResponse> invalid = requireActorAndTarget(request == null ? null : request.getActor(),
                request == null ? null : request.getUserName(), "remove an account");
        if (invalid != null) {
            return invalid;
        }
        try {
            AccountRemoveResponse response = transactionTemplate.execute(status -> {
                UserEntity account = requireAccount(request.getUserName());
                accountRoleService.assertNotSelf(account, request.getActor(), "remove");
                accountRoleService.assertAdminRemains(account, "remove");

                accountRoleService.deleteAllFor(account.getUserId());
                userEntityRepository.delete(account);

                log.info("Account audit | actor={} removed={}", request.getActor(), account.getUsername());
                AccountRemoveResponse body = new AccountRemoveResponse();
                body.setUsername(account.getUsername());
                body.setDeleted(Boolean.TRUE);
                body.setMessage("Sign-in identity removed");
                return body;
            });
            return Result.success(response);
        } catch (AccountGuardException e) {
            return Result.error(e.getCode(), e.getMessage());
        } catch (IllegalStateException e) {
            return Result.error(404, e.getMessage());
        } catch (RuntimeException e) {
            log.error("Removing account [{}] failed", request.getUserName(), e);
            return Result.error(500, "The account could not be removed. Please try again.");
        }
    }

    // ------------------------------------------------------------------ plumbing

    private interface AccountAction {
        AccountDTO apply(UserEntity account);
    }

    private Result<AccountDTO> mutate(String label, String username, AccountAction action) {
        try {
            AccountDTO dto = transactionTemplate.execute(status -> action.apply(requireAccount(username)));
            return Result.success(dto);
        } catch (AccountGuardException e) {
            return Result.error(e.getCode(), e.getMessage());
        } catch (IllegalStateException e) {
            return Result.error(404, e.getMessage());
        } catch (RuntimeException e) {
            log.error("{} failed for [{}]", label, username, e);
            return Result.error(500, "The change could not be saved. Please try again.");
        }
    }

    /**
     * Loads the row inside the caller's transaction so a mutation returns a managed
     * entity. Throws instead of returning empty: every caller means "this account
     * must exist", and 404 is the honest answer when it does not.
     */
    private UserEntity requireAccount(String username) {
        return userEntityRepository.findByUsername(username.trim())
                .orElseThrow(() -> new IllegalStateException("User not found: " + username));
    }

    private <T> Result<T> requireActorAndTarget(String actor, String username, String action) {
        if (StringUtils.isBlank(actor)) {
            return Result.error(400, "An acting admin identity is required");
        }
        if (StringUtils.isBlank(username)) {
            return Result.error(400, "Username is required");
        }
        return null;
    }

    private AccountDTO toDTO(UserEntity entity, List<String> roles) {
        AccountDTO dto = new AccountDTO();
        dto.setUserId(entity.getUserId());
        dto.setUsername(entity.getUsername());
        dto.setFullName(entity.getFullName());
        dto.setRoles(roles);
        dto.setPrimaryRole(entity.getRole());
        // A legacy null means "never set", which every reader here treats as
        // usable rather than blocked; report it that way instead of as null.
        dto.setActive(entity.getIsActive() == null ? Boolean.TRUE : entity.getIsActive());
        dto.setMustChangePassword(entity.getMustChangePassword());
        dto.setCreatedAt(Optional.ofNullable(entity.getCreatedAt())
                .map(value -> value.getTime())
                .orElse(null));
        return dto;
    }

    private static Collection<String> emptyToNull(Collection<String> values) {
        return values == null || values.isEmpty() ? null : values;
    }

    private static String blankToNull(String value) {
        return StringUtils.isBlank(value) ? null : value.trim();
    }

    /**
     * Builds the {@code %…%} LIKE pattern for a contains search over a
     * trimmed, lowercased input. The escape character is always doubled so a
     * literal {@code !} still matches itself. When {@code literal} is set the
     * wildcards {@code %} and {@code _} are escaped away too, giving the
     * buyer-plan picker true substring semantics; the admin screen leaves it
     * false so its operators keep wildcard search.
     */
    private static String containsPattern(String raw, boolean literal) {
        String trimmed = blankToNull(raw);
        if (trimmed == null) {
            return null;
        }
        String lower = trimmed.toLowerCase();
        StringBuilder pattern = new StringBuilder(lower.length() + 2);
        pattern.append('%');
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            boolean wildcard = c == '%' || c == '_';
            if (c == UserEntityRepository.LIKE_ESCAPE || (literal && wildcard)) {
                pattern.append(UserEntityRepository.LIKE_ESCAPE);
            }
            pattern.append(c);
        }
        pattern.append('%');
        return pattern.toString();
    }

    /**
     * Maps the tri-state filter onto the query's string discriminator. Kept here so
     * the repository never has to express "null means both" as a boolean, which its
     * HQL parser cannot do.
     */
    private static String activeFilter(Boolean active) {
        if (active == null) {
            return null;
        }
        return active ? UserEntityRepository.FILTER_ACTIVE : UserEntityRepository.FILTER_INACTIVE;
    }
}
