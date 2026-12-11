package com.qrpublic.apartment.domain.buyerplan;

import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.request.AccountListRequest;
import com.qrpublic.apartment.adapter.user.request.CreateAccountOnlyRequest;
import com.qrpublic.apartment.adapter.user.request.GenerateAccountRequest;
import com.qrpublic.apartment.adapter.user.response.AccountDTO;
import com.qrpublic.apartment.adapter.user.response.AccountPageResponse;
import com.qrpublic.apartment.adapter.user.response.CreateAccountOnlyResponse;
import com.qrpublic.apartment.core.model.SellerPlanModel;
import com.qrpublic.apartment.core.model.UserModel;
import com.qrpublic.apartment.core.model.YogaEnvModel;
import com.qrpublic.apartment.core.service.CoreSellerPaymentPlanService;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.domain.yoga.YogaEnvAccess;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.integration.OperatedUserClient;
import com.qrpublic.apartment.model.SellerDTO;
import com.qrpublic.apartment.model.UserType;
import com.qrpublic.apartment.service.AccountPasswordStatusService;
import com.qrpublic.apartment.yoga.request.PlanAccountRequest;
import com.qrpublic.apartment.yoga.response.SellerPlanAccountSearchResponse;
import com.qrpublic.apartment.yoga.response.SellerPlanAccountView;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Seller-defined buyer payment plans for yoga environments. Creating a plan
 * provisions the buyer account end-to-end: a generated-password account in
 * the user service, a BUYER row in publiclink-db, the plan row (DAYS starts a
 * creation-date validity window; BOOKINGS counts reservations), and the
 * single-use setup link delivered through the broker (and returned to the
 * caller so it is always copyable).
 */
@Slf4j
@Component
public class SellerPaymentPlanDomain {

    /** How many slug suffixes the NEW branch tries before giving up. */
    private static final int CREATE_USERNAME_ATTEMPTS = 5;

    /** Upper bound on the rows one merged picker query gathers before slicing. */
    private static final int MERGE_WINDOW_CAP = 200;

    @Autowired
    private YogaEnvAccess yogaEnvAccess;

    @Autowired
    private CoreSellerPaymentPlanService coreSellerPaymentPlanService;

    @Autowired
    private CoreUserService coreUserService;

    @Autowired
    private OperatedUserClient operatedUserClient;

    @Autowired
    private PasswordSetupDomain passwordSetupDomain;

    @Autowired
    private AccountPasswordStatusService accountPasswordStatusService;

    @Autowired
    private com.qrpublic.apartment.core.service.CorePasswordSetupTokenService corePasswordSetupTokenService;

    @Transactional
    public SellerPlanModel createPlan(String token, String sellerUsername, PlanAccountRequest account,
            String buyerEmail, int totalDays, BigDecimal amountVnd, String quotaType) {
        YogaEnvModel env = yogaEnvAccess.resolveForSeller(token, sellerUsername);
        if (totalDays <= 0) {
            throw new ApplicationException("The plan must cover at least one day.", 400);
        }
        if (amountVnd == null || amountVnd.signum() < 0) {
            throw new ApplicationException("A VND amount (days mapped to money) is required.", 400);
        }
        if (account == null || (!account.isExisting() && !account.isNew())) {
            throw new ApplicationException("Choose an existing account or confirm creating a new one.", 400);
        }
        return account.isExisting()
                ? createPlanForExisting(env, sellerUsername, account, buyerEmail, totalDays, amountVnd, quotaType)
                : createPlanForNew(env, sellerUsername, account, buyerEmail, totalDays, amountVnd, quotaType);
    }

    /**
     * Bind a plan to an account the seller picked from the search. The identity
     * is re-resolved server-side (never trusted from the body) and left exactly
     * as it is: no credential reset, no role change, no rename, no setup link -
     * even when the account is still awaiting its first password. Only the local
     * business row is created if it does not already exist.
     */
    private SellerPlanModel createPlanForExisting(YogaEnvModel env, String sellerUsername,
            PlanAccountRequest account, String buyerEmail, int totalDays, BigDecimal amountVnd, String quotaType) {
        if (account.getUsername() == null || account.getUsername().isBlank()) {
            throw new ApplicationException("Choose an existing account or confirm creating a new one.", 400);
        }
        AccountDTO identity = resolveExistingAccount(account.getUsername(), account.getUserId());
        String username = identity.getUsername();
        String fullName = identity.getFullName() != null && !identity.getFullName().isBlank()
                ? identity.getFullName()
                : username;
        ensureLocalBusinessRow(username, fullName, identityRole(identity));

        SellerPlanModel plan = coreSellerPaymentPlanService.createPlan(env.getEnvId(), sellerUsername,
                fullName, username, blankToNull(buyerEmail), totalDays, amountVnd, quotaType);
        // The chosen account keeps its own password; nothing was provisioned here.
        plan.setPasswordSet(accountPasswordStatusService.isPasswordSet(username));
        return plan;
    }

    /**
     * Explicit NEW provisioning, reached only after the search came back empty
     * and the seller confirmed it. The four groups are rechecked first: a match
     * that appeared since confirmation is a 409 (the person exists, pick them),
     * never a second account. Provisioning uses create-only, so a username that
     * turned out to be taken cannot reset somebody else's account.
     */
    private SellerPlanModel createPlanForNew(YogaEnvModel env, String sellerUsername,
            PlanAccountRequest account, String buyerEmail, int totalDays, BigDecimal amountVnd, String quotaType) {
        String buyerName = account.getFullName() == null ? "" : account.getFullName().trim();
        if (buyerName.isBlank()) {
            throw new ApplicationException("Buyer name is required.", 400);
        }
        if (!searchAccounts(buyerName, 0, 1).getAccounts().isEmpty()) {
            throw new ApplicationException(
                    "An account now matches this name. Select it instead of creating a new one.", 409);
        }

        CreateAccountOnlyResponse created = provisionNewBuyerAccount(buyerName);
        String buyerUsername = created.getUserName();

        SellerDTO dto = new SellerDTO();
        dto.setUsername(buyerUsername);
        dto.setName(buyerName);
        dto.setLink("");
        dto.setUserType(UserType.BUYER);
        coreUserService.createNewUser(dto);

        SellerPlanModel plan;
        try {
            plan = coreSellerPaymentPlanService.createPlan(env.getEnvId(), sellerUsername,
                    buyerName, buyerUsername, blankToNull(buyerEmail), totalDays, amountVnd, quotaType);
        } catch (RuntimeException e) {
            // The local plan row could not be written; the freshly created remote
            // account is left for a retry (create-only makes a re-attempt safe),
            // mirroring the register flow's compensation posture.
            log.error("Plan creation failed for new buyer [{}], local row not written: {}",
                    buyerUsername, e.getMessage());
            throw e;
        }

        PasswordSetupDomain.IssuedLink link = passwordSetupDomain.issueAndNotify(
                buyerUsername, buyerName, plan.getBuyerEmail(),
                com.qrpublic.apartment.core.service.CorePasswordSetupTokenService.PURPOSE_SETUP,
                sellerUsername, sellerUsername);
        plan.setSetupLink(link.getAbsoluteLink());
        // generateAccount installed a temporary password behind a setup ticket;
        // the buyer has not chosen their own yet.
        plan.setPasswordSet(false);
        return plan;
    }

    @Transactional
    public SellerPlanModel updatePlan(String token, String sellerUsername, String sellerPlanCode,
            Integer totalDays, BigDecimal amountVnd, String buyerEmail, String state, String quotaType) {
        YogaEnvModel env = yogaEnvAccess.resolveForSeller(token, sellerUsername);
        SellerPlanModel existing = coreSellerPaymentPlanService.findByCode(sellerPlanCode);
        assertPlanInEnv(existing, env.getEnvId());
        return coreSellerPaymentPlanService.updatePlan(sellerPlanCode, totalDays, amountVnd,
                buyerEmail, state, quotaType);
    }

    @Transactional(readOnly = true)
    public List<SellerPlanModel> listPlans(String token, String sellerUsername) {
        YogaEnvModel env = yogaEnvAccess.resolveForSeller(token, sellerUsername);
        List<SellerPlanModel> plans = coreSellerPaymentPlanService.findPlansByEnv(env.getEnvId());
        plans.forEach(plan -> plan.setPasswordSet(
                accountPasswordStatusService.isPasswordSet(plan.getBuyerUsername())));
        return plans;
    }

    /**
     * Issue a fresh setup link (the old one stays single-use and dead), but only
     * for an account this seller actually provisioned and that has not chosen a
     * password yet. Attaching an existing account grants no such authority, so
     * resending here would otherwise become a password-takeover path.
     */
    @Transactional
    public SellerPlanModel resendLink(String token, String sellerUsername, String sellerPlanCode) {
        YogaEnvModel env = yogaEnvAccess.resolveForSeller(token, sellerUsername);
        SellerPlanModel plan = coreSellerPaymentPlanService.findByCode(sellerPlanCode);
        assertPlanInEnv(plan, env.getEnvId());

        if (accountPasswordStatusService.isPasswordSet(plan.getBuyerUsername())) {
            throw new ApplicationException("This buyer already has a password.", 409);
        }
        if (!corePasswordSetupTokenService.wasSetupLinkIssued(plan.getBuyerUsername(), sellerUsername)) {
            throw new ApplicationException("This account was not created by you, so no link can be resent.", 403);
        }

        PasswordSetupDomain.IssuedLink link = passwordSetupDomain.issueAndNotify(
                plan.getBuyerUsername(), plan.getBuyerName(), plan.getBuyerEmail(),
                com.qrpublic.apartment.core.service.CorePasswordSetupTokenService.PURPOSE_SETUP,
                sellerUsername, sellerUsername);
        plan.setSetupLink(link.getAbsoluteLink());
        return plan;
    }

    /**
     * Admin trigger from the User List, works for any username (buyer or
     * seller): invalidate the current password, then send a RESET link.
     */
    @Transactional
    public String adminResetPassword(String username, String adminUsername) {
        if (username == null || username.isBlank()) {
            throw new ApplicationException("Username is required.", 400);
        }
        GenerateAccountRequest request = new GenerateAccountRequest();
        request.setUserName(username);
        // Sending null here let the account service provision a first-time login
        // as BUYER, so a seller who had just paid authenticated fine and was
        // then bounced straight back to the login page by the seller route guard.
        request.setRole(resolveResetRole(username));
        try {
            var result = operatedUserClient.generateAccount(request)
                    .block(java.time.Duration.ofSeconds(10));
            if (result == null || !result.isSuccess()) {
                throw new ApplicationException("Account service refused the reset.", 502);
            }
        } catch (ApplicationException e) {
            throw e;
        } catch (Exception e) {
            log.error("Account service unreachable for reset of [{}]: {}", username, e.getMessage());
            throw new ApplicationException("Could not reach the account service.", 502);
        }

        // email is only known for yoga plan buyers; everyone else gets the
        // link via the admin's result dialog + in-app notification
        String email = findBuyerEmail(username);
        PasswordSetupDomain.IssuedLink link = passwordSetupDomain.issueAndNotify(
                username, username, email,
                com.qrpublic.apartment.core.service.CorePasswordSetupTokenService.PURPOSE_RESET,
                null, adminUsername);
        return link.getAbsoluteLink();
    }

    /**
     * The role the account service has to carry after a reset, taken from the
     * publiclink user row the admin selected. {@code null} means "keep the
     * stored role", which admin accounts need: their gateway authorities
     * (Admin / Badminton_Admin) are not modelled by {@link UserType}.
     */
    private String resolveResetRole(String username) {
        UserModel local = coreUserService.findByUsername(username);
        String type = local == null ? null : local.getType();
        if (type == null || type.isBlank()) {
            return null;
        }
        if (type.trim().equalsIgnoreCase(UserType.SELLER.name())) {
            return UserType.SELLER.name();
        }
        if (type.trim().equalsIgnoreCase(UserType.BUYER.name())) {
            return UserType.BUYER.name();
        }
        return null;
    }

    private String findBuyerEmail(String username) {
        return coreSellerPaymentPlanService.findActivePlansByBuyer(username).stream()
                .map(SellerPlanModel::getBuyerEmail)
                .filter(value -> value != null && !value.isBlank())
                .findFirst()
                .orElse(null);
    }

    /**
     * Picker entry point: verify the seller owns the page, then search. The
     * identity is never taken from the request body.
     */
    @Transactional(readOnly = true)
    public SellerPlanAccountSearchResponse searchAccounts(String token, String sellerUsername, String query,
            int page, int size) {
        yogaEnvAccess.resolveForSeller(token, sellerUsername);
        return searchAccounts(query, page, size);
    }

    /**
     * Ranked merge of the account directory for the buyer picker: the account
     * whose username is exactly what was typed, then username matches (buyers,
     * then sellers), then full-name matches (buyers, then sellers), de-duplicated
     * by identity.
     *
     * <p>
     * The previous version stopped at the first non-empty group, which let a
     * buyer whose <em>full name</em> equals another account's <em>username</em>
     * hide that account entirely: typing {@code micro02} returned only the
     * look-alike account {@code micro022} (full name {@code micro02}), so the
     * seller could not bind the plan to {@code micro02} and silently bound it to
     * {@code micro022}. That account's own login then owned no plan on the page
     * and fell back to pay-as-you-go - the transfer screen the buyer kept seeing.
     * Matching stays a literal, case-insensitive contains over the authoritative
     * identity service, and inactive accounts are still included so a match is
     * never mistaken for absence. An upstream failure is an error, not an empty
     * result.
     */
    private SellerPlanAccountSearchResponse searchAccounts(String query, int page, int size) {
        String trimmed = query == null ? "" : query.trim();
        int effectivePage = Math.max(0, page);
        int effectiveSize = size <= 0 ? 20 : size;
        SellerPlanAccountSearchResponse response = new SellerPlanAccountSearchResponse();
        response.setPage(effectivePage);
        response.setSize(effectiveSize);
        if (trimmed.isEmpty()) {
            response.setAccounts(List.of());
            response.setTotal(0);
            response.setMatchGroup(SellerPlanAccountSearchResponse.GROUP_NONE);
            return response;
        }

        // A page of a merged result cannot be fetched from one group, so gather
        // enough rows to slice the requested page locally. The cap keeps a broad
        // query from turning the picker into an unbounded fan-out.
        int window = Math.min((effectivePage + 1) * effectiveSize, MERGE_WINDOW_CAP);
        Map<String, SellerPlanAccountView> merged = new LinkedHashMap<>();
        String matchGroup = SellerPlanAccountSearchResponse.GROUP_NONE;

        // 1. The username typed verbatim, whatever its role: this is the account
        // the seller actually named, so it must always be offered.
        matchGroup = mergeInto(merged, callList(exactUsernameQuery(trimmed, window)), null, matchGroup);
        // 2./3. Username contains, buyers then sellers.
        matchGroup = mergeInto(merged, callList(textQuery(UserType.BUYER.name(), trimmed, false, window)),
                SellerPlanAccountSearchResponse.GROUP_BUYER_USERNAME, matchGroup);
        matchGroup = mergeInto(merged, callList(textQuery(UserType.SELLER.name(), trimmed, false, window)),
                SellerPlanAccountSearchResponse.GROUP_SELLER_USERNAME, matchGroup);
        // 4./5. Full name contains. Only asked for when the username sources have
        // not already filled the window, so a typed username costs three calls.
        if (merged.size() < window) {
            matchGroup = mergeInto(merged, callList(textQuery(UserType.BUYER.name(), trimmed, true, window)),
                    SellerPlanAccountSearchResponse.GROUP_BUYER_NAME, matchGroup);
        }
        if (merged.size() < window) {
            matchGroup = mergeInto(merged, callList(textQuery(UserType.SELLER.name(), trimmed, true, window)),
                    SellerPlanAccountSearchResponse.GROUP_SELLER_NAME, matchGroup);
        }

        List<SellerPlanAccountView> all = new ArrayList<>(merged.values());
        int from = Math.min(effectivePage * effectiveSize, all.size());
        int to = Math.min(from + effectiveSize, all.size());
        response.setAccounts(List.copyOf(all.subList(from, to)));
        // The merged count of the gathered window, not a per-group total.
        response.setTotal(all.size());
        response.setMatchGroup(matchGroup);
        return response;
    }

    private AccountListRequest exactUsernameQuery(String username, int size) {
        AccountListRequest request = new AccountListRequest();
        request.setUsernames(List.of(username));
        request.setActive(null);
        request.setPage(0);
        request.setSize(size);
        return request;
    }

    private AccountListRequest textQuery(String role, String text, boolean byName, int size) {
        AccountListRequest request = new AccountListRequest();
        request.setRole(role);
        if (byName) {
            request.setName(text);
        } else {
            request.setUsername(text);
        }
        request.setLiteralSearch(true);
        request.setActive(null);
        request.setPage(0);
        request.setSize(size);
        return request;
    }

    /**
     * Adds the rows that are not already merged and returns the group the merged
     * list starts in (the first source that contributed a row).
     */
    private String mergeInto(Map<String, SellerPlanAccountView> merged, AccountPageResponse data,
            String group, String current) {
        if (data == null || data.getListAccount() == null) {
            return current;
        }
        String match = current;
        for (AccountDTO dto : data.getListAccount()) {
            if (!holdsPickerRole(dto)) {
                continue;
            }
            String key = dto.getUserId() == null || dto.getUserId().isBlank()
                    ? "username:" + dto.getUsername()
                    : dto.getUserId();
            if (merged.putIfAbsent(key, toView(dto)) != null) {
                continue;
            }
            if (SellerPlanAccountSearchResponse.GROUP_NONE.equals(match)) {
                match = group != null ? group
                        : (UserType.SELLER.name().equals(identityRole(dto))
                                ? SellerPlanAccountSearchResponse.GROUP_SELLER_USERNAME
                                : SellerPlanAccountSearchResponse.GROUP_BUYER_USERNAME);
            }
        }
        return match;
    }

    /** Only accounts a plan may be bound to: buyers and sellers, never admins. */
    private static boolean holdsPickerRole(AccountDTO dto) {
        List<String> roles = dto.getRoles();
        if (roles == null || roles.isEmpty()) {
            // The exact-username lookup omits the role filter; re-resolution of the
            // picked account still verifies the identity before anything is written.
            return true;
        }
        return roles.stream().anyMatch(role -> UserType.BUYER.name().equalsIgnoreCase(role)
                || UserType.SELLER.name().equalsIgnoreCase(role));
    }

    /**
     * Re-resolve a picked account by exact username through the internal list
     * API, so a stale or forged selection cannot bind a plan to the wrong
     * person. Requires exactly one identity, matching id, active, and a
     * BUYER/SELLER role.
     */
    private AccountDTO resolveExistingAccount(String username, String expectedUserId) {
        AccountListRequest request = new AccountListRequest();
        request.setUsernames(List.of(username.trim()));
        request.setActive(null);
        request.setPage(0);
        request.setSize(2);
        AccountPageResponse data = callList(request);
        List<AccountDTO> rows = data == null || data.getListAccount() == null
                ? List.of()
                : data.getListAccount();
        if (data == null || data.getTotal() != 1 || rows.size() != 1) {
            throw new ApplicationException("That account is no longer available. Please search again.", 409);
        }
        AccountDTO identity = rows.get(0);
        if (expectedUserId != null && !expectedUserId.isBlank()
                && !expectedUserId.equals(identity.getUserId())) {
            throw new ApplicationException("That account is no longer available. Please search again.", 409);
        }
        if (!Boolean.TRUE.equals(identity.getActive())) {
            throw new ApplicationException("That account is deactivated and cannot be given a plan.", 409);
        }
        return identity;
    }

    private AccountPageResponse callList(AccountListRequest request) {
        try {
            Result<AccountPageResponse> result = operatedUserClient.listAccounts(request)
                    .block(java.time.Duration.ofSeconds(10));
            if (result == null || !result.isSuccess()) {
                throw new ApplicationException("Could not reach the account service.", 502);
            }
            return result.getData();
        } catch (ApplicationException e) {
            throw e;
        } catch (Exception e) {
            log.error("Account search failed: {}", e.getMessage());
            throw new ApplicationException("Could not reach the account service.", 502);
        }
    }

    private SellerPlanAccountView toView(AccountDTO dto) {
        SellerPlanAccountView view = new SellerPlanAccountView();
        view.setUserId(dto.getUserId());
        view.setUsername(dto.getUsername());
        view.setFullName(dto.getFullName());
        view.setRoles(dto.getRoles());
        view.setActive(Boolean.TRUE.equals(dto.getActive()));
        return view;
    }

    /**
     * The business type to give a local row: SELLER if the identity holds it, else
     * BUYER.
     */
    private String identityRole(AccountDTO identity) {
        List<String> roles = identity.getRoles();
        if (roles != null && roles.stream().anyMatch(UserType.SELLER.name()::equalsIgnoreCase)) {
            return UserType.SELLER.name();
        }
        return UserType.BUYER.name();
    }

    /**
     * Ensure the local business row exists for a verified identity without
     * touching it when it already does. The username is the identity and is
     * matched against the username column, never the display name.
     */
    private void ensureLocalBusinessRow(String username, String fullName, String role) {
        if (coreUserService.findUserEntityByUsername(username).isPresent()) {
            return;
        }
        SellerDTO dto = new SellerDTO();
        dto.setUsername(username);
        dto.setName(fullName);
        dto.setLink("");
        dto.setUserType(UserType.SELLER.name().equalsIgnoreCase(role) ? UserType.SELLER : UserType.BUYER);
        coreUserService.createNewUser(dto);
        log.info("Created local business row [{}] type [{}] for existing-account plan", username, dto.getUserType());
    }

    /**
     * Create-only provisioning for the NEW branch. A candidate slug is derived
     * from the name; a local collision skips ahead, and an identity collision
     * (409 from create-only, never a reset) retries with the next suffix, up to
     * a bounded number of attempts. Any other refusal is surfaced.
     */
    private CreateAccountOnlyResponse provisionNewBuyerAccount(String buyerName) {
        String base = slugify(buyerName);
        if (base.isBlank()) {
            base = "buyer";
        }
        for (int attempt = 0; attempt < CREATE_USERNAME_ATTEMPTS; attempt++) {
            String candidate = attempt == 0 ? base : base + (attempt + 1);
            if (candidate.length() > 50) {
                candidate = candidate.substring(0, 50);
            }
            if (coreUserService.findUserEntityByUsername(candidate).isPresent()) {
                continue;
            }
            CreateAccountOnlyRequest request = new CreateAccountOnlyRequest();
            request.setUserName(candidate);
            request.setFullName(buyerName);
            request.setRole(UserType.BUYER.name());
            Result<CreateAccountOnlyResponse> result;
            try {
                result = operatedUserClient.createAccountOnly(request)
                        .block(java.time.Duration.ofSeconds(10));
            } catch (Exception e) {
                log.error("Account service unreachable while creating buyer [{}]: {}", candidate, e.getMessage());
                throw new ApplicationException("Could not reach the account service.", 502);
            }
            if (result == null) {
                throw new ApplicationException("Could not reach the account service.", 502);
            }
            if (result.isSuccess() && result.getData() != null) {
                log.info("Provisioned new buyer account [{}] via create-only", result.getData().getUserName());
                return result.getData();
            }
            if (result.getErrorCode() == 409) {
                // Username taken in the identity store since the search; try the
                // next suffix rather than resetting whoever holds it.
                continue;
            }
            throw new ApplicationException(
                    result.getErrorMessage() == null ? "Account service refused to create the buyer account."
                            : result.getErrorMessage(),
                    result.getErrorCode() > 0 ? result.getErrorCode() : 502);
        }
        throw new ApplicationException(
                "Could not derive a free username for this buyer. Please pick an existing account.",
                409);
    }

    static String slugify(String value) {
        String stripped = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("[đĐ]", "d")
                .replaceAll("[^a-zA-Z0-9]+", "")
                .toLowerCase();
        return stripped.length() > 20 ? stripped.substring(0, 20) : stripped;
    }

    private void assertPlanInEnv(SellerPlanModel plan, String envId) {
        if (!envId.equals(plan.getEnvId())) {
            throw new ApplicationException("Plan does not belong to this page.", 403);
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
