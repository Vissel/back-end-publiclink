package com.qrpublic.apartment.domain.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qrpublic.apartment.adapter.security.Role;
import com.qrpublic.apartment.adapter.user.request.AccountListRequest;
import com.qrpublic.apartment.adapter.user.request.AccountRemoveRequest;
import com.qrpublic.apartment.adapter.user.request.AccountStatusRequest;
import com.qrpublic.apartment.adapter.user.request.AccountUpdateRequest;
import com.qrpublic.apartment.adapter.user.request.RoleChangeRequest;
import com.qrpublic.apartment.adapter.user.response.AccountDTO;
import com.qrpublic.apartment.adapter.user.response.AccountPageResponse;
import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.entity.User;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.integration.OperatedUserClient;
import com.qrpublic.apartment.repository.UserRepository;
import com.qrpublic.apartment.requestmodel.Pagination;
import com.qrpublic.apartment.service.CallerRoleService;
import com.qrpublic.apartment.user.request.AdminAccountListRequest;
import com.qrpublic.apartment.user.response.AdminAccountListResponse;
import com.qrpublic.apartment.user.response.AdminAccountRemoveResponse;
import com.qrpublic.apartment.user.response.AdminAccountResponse;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Admin account management: the bridge between the workspace and the account
 * service.
 *
 * <p>
 * The split follows the same line the rest of this service already draws.
 * Identity
 * and roles live only in the account service, so every mutation here is a
 * remote
 * call and the account service is what enforces the guards (an admin cannot
 * revoke
 * their own admin role, the last active administrator cannot be stripped). What
 * this class owns is the join with the business row: the list an admin reads
 * shows
 * an email and a business type that the identity table does not have, and those
 * columns are only ever answered from here.
 *
 * <p>
 * Removing an account deletes its sign-in identity and deliberately leaves the
 * business row. Two foreign keys point at it - {@code request.created_by} and
 * {@code payment_plan_user.user_id} - so cascading would rewrite sale history
 * that
 * has to stay explainable. The person simply stops being able to log in.
 *
 * <p>
 * Runs on the elastic scheduler behind the service template, like the other
 * account-service flows, because every method here blocks on a remote call.
 */
@Slf4j
@Component
public class AccountManageDomain {

    private static final Duration REMOTE_TIMEOUT = Duration.ofSeconds(10);
    private static final int DEFAULT_PAGE_SIZE = 20;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    private OperatedUserClient operatedUserClient;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CoreUserService coreUserService;

    @Autowired
    private CallerRoleService callerRoleService;

    /** The role names the admin may grant, in precedence order. */
    public List<String> grantableRoles() {
        return Role.allAuthorities();
    }

    /**
     * One page of accounts, joined with their business rows.
     *
     * <p>
     * Email is filtered here rather than remotely: it exists only on the business
     * row. Matching names are resolved first and handed to the account service as a
     * username restriction, and when nothing matches the remote call is skipped
     * entirely - an empty email filter must not turn into "no filter at all".
     */
    public AdminAccountListResponse listAccounts(Pagination<AdminAccountListRequest> pagination, String actor) {
        AdminAccountListRequest filter = firstOf(pagination);
        int page = pagination == null || pagination.getPage() < 0 ? 0 : pagination.getPage();
        int size = pagination == null || pagination.getSize() <= 0 ? DEFAULT_PAGE_SIZE : pagination.getSize();

        List<String> emailMatches = null;
        if (StringUtils.isNotBlank(filter.getEmail())) {
            emailMatches = userRepository.findUserNamesByEmailContaining(filter.getEmail().trim());
            if (emailMatches.isEmpty()) {
                return emptyPage();
            }
        }

        AccountListRequest request = new AccountListRequest();
        request.setPage(page);
        request.setSize(size);
        request.setUsername(blankToNull(filter.getUsername()));
        request.setName(blankToNull(filter.getName()));
        request.setRole(blankToNull(filter.getRole()));
        request.setActive(filter.getActive());
        request.setUsernames(emailMatches);

        AccountPageResponse remote = call(operatedUserClient.listAccounts(request),
                "The account list could not be read.", 502);

        List<AccountDTO> accounts = remote == null || remote.getListAccount() == null
                ? List.of()
                : remote.getListAccount();

        Map<String, User> businessByName = accounts.isEmpty()
                ? Map.of()
                : userRepository.findByUserNames(accounts.stream().map(AccountDTO::getUsername).toList()).stream()
                        .collect(Collectors.toMap(User::getUserName, Function.identity(), (first, second) -> first));

        AdminAccountListResponse response = new AdminAccountListResponse();
        response.setTotal(remote == null ? 0 : remote.getTotal());
        response.setListUser(accounts.stream().map(account -> {
            AdminAccountResponse row = toResponse(account);
            User business = businessByName.get(account.getUsername());
            row.setHasBusinessRow(business != null);
            if (business != null) {
                row.setEmail(business.getEmail());
                row.setBusinessType(business.getType());
                // The business display name is what the rest of the workspace shows,
                // so it wins over a stale identity value.
                if (StringUtils.isNotBlank(business.getName())) {
                    row.setName(business.getName());
                }
            }
            return row;
        }).toList());
        return response;
    }

    /**
     * Grant one role. Other grants on the account are untouched, which is the whole
     * point of the operation: adding WRITER to a seller must not cost them SELLER.
     */
    public AdminAccountResponse grantRole(String username, String role, String actor) {
        RoleChangeRequest request = roleRequest(username, role, actor);
        AccountDTO updated = call(operatedUserClient.addRole(request),
                "The role could not be granted.", 502);
        callerRoleService.evict(username);
        log.info("Admin [{}] granted [{}] to [{}]", actor, role, username);
        return toResponse(updated);
    }

    public AdminAccountResponse revokeRole(String username, String role, String actor) {
        RoleChangeRequest request = roleRequest(username, role, actor);
        AccountDTO updated = call(operatedUserClient.revokeRole(request),
                "The role could not be revoked.", 502);
        // The acting admin may have just changed their own capability set, and the
        // five-minute cache must not keep treating them as what they were.
        callerRoleService.evict(username);
        log.info("Admin [{}] revoked [{}] from [{}]", actor, role, username);
        return toResponse(updated);
    }

    public AdminAccountResponse setActive(String username, boolean active, String actor) {
        AccountStatusRequest request = new AccountStatusRequest();
        request.setUserName(username.trim());
        request.setActive(active);
        request.setActor(actor);
        AccountDTO updated = call(operatedUserClient.setAccountStatus(request),
                "The account status could not be changed.", 502);
        callerRoleService.evict(username);
        log.info("Admin [{}] set account [{}] active={}", actor, username, active);
        return toResponse(updated);
    }

    /**
     * Edit the display name and email. Both stores are written: the identity,
     * because news and chat show it, and the business row, because every other
     * listing in the workspace reads it from there.
     */
    public AdminAccountResponse update(String username, String name, String email, String actor) {
        AccountUpdateRequest request = new AccountUpdateRequest();
        request.setUserName(username.trim());
        request.setFullName(blankToNull(name));
        request.setActor(actor);
        AccountDTO updated = call(operatedUserClient.updateAccount(request),
                "The account could not be updated.", 502);

        coreUserService.findUserEntityByUsername(username.trim())
                .ifPresent(business -> coreUserService.updateContactDetailsByAdmin(business, name, email));

        return toResponse(updated);
    }

    /**
     * Remove the sign-in identity. The business row survives, and the response says
     * so, because an admin who cannot tell the two apart will assume history went
     * with it.
     */
    public AdminAccountRemoveResponse remove(String username, String actor) {
        AccountRemoveRequest request = new AccountRemoveRequest();
        request.setUserName(username.trim());
        request.setActor(actor);
        call(operatedUserClient.removeAccount(request), "The account could not be removed.", 502);

        callerRoleService.evict(username);
        boolean businessRetained = coreUserService
                .findUserEntityByUsername(username.trim())
                .isPresent();

        log.info("Admin [{}] removed sign-in identity [{}], business row retained={}",
                actor, username, businessRetained);

        AdminAccountRemoveResponse response = new AdminAccountRemoveResponse();
        response.setUsername(username.trim());
        response.setDeleted(Boolean.TRUE);
        response.setBusinessRowRetained(businessRetained);
        response.setMessage(businessRetained
                ? "Sign-in identity removed. Existing sale and payment records are kept."
                : "Sign-in identity removed.");
        return response;
    }

    // ------------------------------------------------------------------ plumbing

    private RoleChangeRequest roleRequest(String username, String role, String actor) {
        if (StringUtils.isBlank(role)) {
            throw new ApplicationException("A role is required.", 400);
        }
        if (Role.isKnown(role)) {
            // Send the canonical value even if the admin's picker sent a different
            // casing, so a stored role always matches what the gateway compares.
            role = Role.fromAuthority(role).map(Role::getAuthority).orElse(role);
        }
        RoleChangeRequest request = new RoleChangeRequest();
        request.setUserName(StringUtils.trimToEmpty(username));
        request.setRole(role);
        request.setActor(actor);
        return request;
    }

    /**
     * Blocks on one account-service call and turns every failure shape into an
     * {@link ApplicationException} the admin screen can display.
     *
     * <p>
     * Three shapes have to be handled, because the account service reports a
     * refusal both ways depending on the route: a 200 carrying an unsuccessful
     * {@link Result}, and a 4xx whose body is that same {@code Result} - where the
     * status code is the meaning (403 self-guard, 409 last administrator) and the
     * text is the reason a human needs. A transport failure is always 502, since
     * "the account service is down" must not read as "your change was rejected".
     */
    private <T> T call(Mono<? extends Result<T>> mono, String fallbackMessage, int transportStatus) {
        try {
            Result<T> result = mono.block(REMOTE_TIMEOUT);
            if (result == null) {
                throw new ApplicationException(fallbackMessage, transportStatus);
            }
            if (!result.isSuccess()) {
                int status = result.getErrorCode() > 0 ? result.getErrorCode() : 400;
                throw new ApplicationException(
                        StringUtils.defaultIfBlank(result.getErrorMessage(), fallbackMessage), status);
            }
            return result.getData();
        } catch (WebClientResponseException e) {
            throw new ApplicationException(refusalReason(e, fallbackMessage), e.getStatusCode().value());
        } catch (ApplicationException e) {
            throw e;
        } catch (Exception e) {
            log.error("Account service call failed: {}", e.getMessage(), e);
            throw new ApplicationException("The account service is unreachable. Please try again.", 502);
        }
    }

    /**
     * The account service's own refusal text when it sent one, else the generic
     * one.
     */
    private String refusalReason(WebClientResponseException e, String fallbackMessage) {
        try {
            JsonNode body = objectMapper.readTree(e.getResponseBodyAsString());
            String message = body.path("errorMessage").asText("");
            if (StringUtils.isNotBlank(message)) {
                return message;
            }
        } catch (Exception ignored) {
            // A non-JSON error body means the refusal text is unavailable, which is
            // exactly what the fallback message is for.
        }
        return fallbackMessage;
    }

    private AdminAccountResponse toResponse(AccountDTO account) {
        if (account == null) {
            return null;
        }
        AdminAccountResponse response = new AdminAccountResponse();
        response.setUsername(account.getUsername());
        response.setName(account.getFullName());
        response.setRoles(account.getRoles());
        response.setPrimaryRole(account.getPrimaryRole());
        response.setActive(account.getActive());
        response.setMustChangePassword(account.getMustChangePassword());
        response.setCreatedAt(account.getCreatedAt());
        return response;
    }

    private AdminAccountListResponse emptyPage() {
        AdminAccountListResponse response = new AdminAccountListResponse();
        response.setTotal(0);
        response.setListUser(List.of());
        return response;
    }

    private AdminAccountListRequest firstOf(Pagination<AdminAccountListRequest> pagination) {
        if (pagination == null || pagination.getListData() == null || pagination.getListData().isEmpty()) {
            return new AdminAccountListRequest();
        }
        return pagination.getListData().get(0);
    }

    private static String blankToNull(String value) {
        return StringUtils.isBlank(value) ? null : value.trim();
    }
}
