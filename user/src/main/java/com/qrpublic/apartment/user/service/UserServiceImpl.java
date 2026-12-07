package com.qrpublic.apartment.user.service;

import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.request.SuperAdminResetPasswordRequest;
import com.qrpublic.apartment.adapter.user.response.SuperAdminPassChangeResponse;
import com.qrpublic.apartment.adapter.user.response.SuperAdminResetPasswordResponse;
import com.qrpublic.apartment.user.core.UserServiceCore;
import com.qrpublic.apartment.user.entity.ProfileEntity;
import com.qrpublic.apartment.user.entity.UserAuthEntity;
import com.qrpublic.apartment.user.entity.UserAvatarEntity;
import com.qrpublic.apartment.user.entity.UserEntity;
import com.qrpublic.apartment.user.exception.UserDeleteException;
import com.qrpublic.apartment.user.exception.UserErrorEnum;
import com.qrpublic.apartment.user.exception.UserNotFoundException;
import com.qrpublic.apartment.user.mail.MailSenderService;
import com.qrpublic.apartment.user.mail.MailSendResult;
import com.qrpublic.apartment.user.mail.MailTemplates;
import com.qrpublic.apartment.user.model.User;
import com.qrpublic.apartment.user.model.UserType;
import com.qrpublic.apartment.user.repository.UserAuthEntityRepository;
import com.qrpublic.apartment.user.repository.UserAvatarRepository;
import com.qrpublic.apartment.user.repository.UserEntityRepository;
import com.qrpublic.apartment.user.service.request.ChangeOwnPasswordRequest;
import com.qrpublic.apartment.user.service.request.ChangePasswordRequest;
import com.qrpublic.apartment.user.service.request.CreateUserAuthRequest;
import com.qrpublic.apartment.user.service.request.UserCreateRequest;
import com.qrpublic.apartment.user.service.request.UserDeleteRequest;
import com.qrpublic.apartment.user.service.request.UserUpdateRequest;
import com.qrpublic.apartment.user.service.response.AvatarResponse;
import com.qrpublic.apartment.user.service.response.ChangePasswordResponse;
import com.qrpublic.apartment.user.service.response.CreateUserAuthResponse;
import com.qrpublic.apartment.user.service.response.FoundUserResponse;
import com.qrpublic.apartment.user.service.response.RegisterAdminResponse;
import com.qrpublic.apartment.user.service.response.UserCreateResponse;
import com.qrpublic.apartment.user.service.response.UserDeleteResponse;
import com.qrpublic.apartment.user.service.response.UserPasswordStatusResponse;
import com.qrpublic.apartment.user.service.response.UserUpdateResponse;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.qrpublic.apartment.adapter.template.Result.success;

@Slf4j
@Service
public class UserServiceImpl implements UserService {

    @Autowired
    private UserEntityRepository userEntityRepository;

    @Autowired
    private UserAuthEntityRepository userAuthEntityRepository;

    @Autowired
    private UserAvatarRepository userAvatarRepository;

    @Autowired
    UserServiceCore userServiceCore;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private RsaClient rsaClient;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MailSenderService mailSenderService;

    @Autowired
    private MailTemplates mailTemplates;

    @Autowired
    private AdminPassChangeTicketStore ticketStore;

    @Autowired
    private AccountRoleService accountRoleService;

    @Value("${admin.passchange.mail.recipient:}")
    private String otpRecipient;

    @Value("${admin.passchange.mail.reply-to:}")
    private String otpReplyTo;

    @Value("${admin.passchange.allowed-roles:Admin,Badminton_Admin}")
    private String allowedRolesCsv;

    private final SecureRandom secureRandom = new SecureRandom();

    private final TransactionTemplate transactionTemplate;

    public UserServiceImpl(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
    }

    @Override
    public Mono<Result<FoundUserResponse>> findByUserName(String userName) {
        return Mono.fromCallable(() -> {
            User userModel = userServiceCore.doFindUserByUsername(userName);
            if (userModel != null) {
                return Result.<FoundUserResponse>success(mapToFoundUserResponse(userModel));
            }
            return Result.<FoundUserResponse>error(404, "User not found");
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Result<UserPasswordStatusResponse>> passwordStatus(String userName) {
        return Mono.fromCallable(() -> {
            if (StringUtils.isBlank(userName)) {
                return Result.<UserPasswordStatusResponse>error(400, "Username is required");
            }
            User account = userServiceCore.doFindUserByUsername(userName);
            if (account == null) {
                return Result.<UserPasswordStatusResponse>error(404, "User not found");
            }

            UserPasswordStatusResponse response = new UserPasswordStatusResponse();
            response.setUserName(account.getUsername());
            // Provisioning and admin reset install a generated password and set
            // mustChangePassword. Only the account holder redeeming the setup
            // link clears that flag, so it is the authoritative "not set yet"
            // signal even though a BCrypt hash already exists.
            response.setPasswordSet(StringUtils.isNotBlank(account.getPassword())
                    && !Boolean.TRUE.equals(account.getMustChangePassword()));
            return Result.success(response);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Result<UserCreateResponse>> createUser(UserCreateRequest userCreateRequest) {
        return Mono.fromCallable(() -> transactionTemplate.execute(status -> doCreateUser(userCreateRequest)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Result<UserUpdateResponse>> updateUser(UserUpdateRequest userUpdateRequest) {
        return Mono.fromCallable(() -> transactionTemplate.execute(status -> doUpdateUser(userUpdateRequest)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Result<UserDeleteResponse>> deleteUserByUsername(UserDeleteRequest userDeleteRequest) {
        return Mono.fromCallable(() -> transactionTemplate.execute(status -> doDeleteUser(userDeleteRequest)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Result<CreateUserAuthResponse>> createUserAuth(CreateUserAuthRequest createUserAuthRequest) {
        return Mono.fromCallable(() -> transactionTemplate.execute((status) -> doCreateUserAuth(createUserAuthRequest)))
                .subscribeOn(Schedulers.boundedElastic())
                .doOnError(
                        ex -> log.error("Failed to create user auth for {}", createUserAuthRequest.getUserName(), ex))
                .onErrorReturn(Result.error(UserErrorEnum.USER_CREATE_AUTH_ERROR.getCode(),
                        UserErrorEnum.USER_CREATE_AUTH_ERROR.getMessage()));

    }

    @Override
    public Mono<Result<RegisterAdminResponse>> registerAdmin(String userName, String role) {
        return Mono.fromCallable(() -> transactionTemplate.execute(status -> doRegisterAdmin(userName, role)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Result<RegisterAdminResponse>> resetChangeTicket(String userName) {
        return Mono.fromCallable(() -> transactionTemplate.execute(status -> doResetChangeTicket(userName)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Result<UserCreateResponse>> generateAccount(String userName, String fullName, String role) {
        return Mono
                .fromCallable(() -> transactionTemplate.execute(status -> doGenerateAccount(userName, fullName, role)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Create-or-reset without ever handing the generated password to the
     * caller: the account holder picks the real password through the setup
     * link. Existing users keep their role unless one is supplied.
     */
    protected Result<UserCreateResponse> doGenerateAccount(String userName, String fullName, String role) {
        if (StringUtils.isBlank(userName)) {
            return Result.error(400, "Username is required");
        }
        String generatedPassword = generateFirstPassword();
        String effectiveRole = StringUtils.isNotBlank(role) ? role : UserType.BUYER.name();

        return userEntityRepository.findByUsername(userName)
                .map(existing -> {
                    existing.setPassword(passwordEncoder.encode(generatedPassword));
                    existing.setMustChangePassword(true);
                    existing.setIsActive(true);
                    if (StringUtils.isNotBlank(fullName)) {
                        existing.setFullName(fullName);
                    }
                    // The caller knows the real role (a seller reset from the user
                    // list arrives as SELLER); applying it also repairs rows that
                    // an earlier role-less reset defaulted to BUYER.
                    if (StringUtils.isNotBlank(role)) {
                        existing.setRole(role);
                        // A reset that names the real role must make it revokable
                        // from the admin list too; rows an earlier role-less reset
                        // defaulted to BUYER gain the grant being asserted here.
                        accountRoleService.mirrorPrimaryRole(existing.getUserId(), role, "provisioned");
                    }
                    userEntityRepository.save(existing);
                    log.info("Password invalidated for existing account [{}], setup link required", userName);

                    UserCreateResponse response = new UserCreateResponse();
                    response.setUserName(existing.getUsername());
                    response.setFullName(existing.getFullName());
                    response.setRole(existing.getRole());
                    return success(response);
                })
                .orElseGet(() -> {
                    User user = new User();
                    user.setUsername(userName);
                    user.setPlainTextPassword(generatedPassword);
                    user.setFullName(fullName);
                    user.setRole(effectiveRole);
                    user.setIsActive(true);
                    user.setMustChangePassword(true);
                    UserEntity saved = createNewUser(user);
                    log.info("Generated account [{}] role [{}], first password {} (masked)",
                            userName, effectiveRole, PasswordMasker.maskPassword(generatedPassword));

                    UserCreateResponse response = new UserCreateResponse();
                    response.setUserName(saved.getUsername());
                    response.setFullName(saved.getFullName());
                    response.setRole(saved.getRole());
                    return success(response);
                });
    }

    @Override
    public Mono<Result<UserCreateResponse>> createAccountOnly(String userName, String fullName, String role) {
        return Mono.fromCallable(
                () -> transactionTemplate.execute(status -> doCreateAccountOnly(userName, fullName, role)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Create-only counterpart of {@link #doGenerateAccount}: a taken username is
     * a refusal, never a reset. The pessimistic-lock read plus the unique
     * username column make concurrent creation of the same brand-new name
     * collide on the insert, which is caught and reported as 409 with nothing
     * written, so the caller can retry with a different candidate.
     */
    protected Result<UserCreateResponse> doCreateAccountOnly(String userName, String fullName, String role) {
        if (StringUtils.isBlank(userName)) {
            return Result.error(400, "Username is required");
        }
        if (userEntityRepository.findByUsername(userName).isPresent()) {
            return Result.error(409, "That username is already taken.");
        }
        String generatedPassword = generateFirstPassword();
        String effectiveRole = StringUtils.isNotBlank(role) ? role : UserType.BUYER.name();
        User user = new User();
        user.setUsername(userName);
        user.setPlainTextPassword(generatedPassword);
        user.setFullName(fullName);
        user.setRole(effectiveRole);
        user.setIsActive(true);
        user.setMustChangePassword(true);
        UserEntity saved;
        try {
            saved = createNewUser(user);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // A concurrent creation won the unique index between the read above
            // and this insert. Nothing of ours was written.
            log.info("Create-only raced on username [{}], reporting taken", userName);
            return Result.error(409, "That username is already taken.");
        }
        log.info("Created account-only [{}] role [{}] for setup-link provisioning", userName, effectiveRole);
        UserCreateResponse response = new UserCreateResponse();
        response.setUserId(saved.getUserId());
        response.setUserName(saved.getUsername());
        response.setFullName(saved.getFullName());
        response.setRole(saved.getRole());
        return success(response);
    }

    @Override
    public Mono<Result<ChangePasswordResponse>> changePassword(ChangePasswordRequest changePasswordRequest) {
        return Mono.fromCallable(() -> transactionTemplate.execute(status -> doChangePassword(changePasswordRequest)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * A data URL of a base64 image, capped so an avatar row stays small: the
     * browser resizes to 256x256 before uploading, 400k base64 characters is
     * roughly 300 KB of image and is far above what a square photo needs.
     */
    private static final Pattern AVATAR_DATA_URL = Pattern
            .compile("^data:image/(png|jpeg|webp);base64,([A-Za-z0-9+/=]+)$");
    private static final int AVATAR_MAX_BASE64_LENGTH = 400_000;

    @Override
    public Mono<Result<AvatarResponse>> findAvatar(String userName) {
        return Mono.fromCallable(() -> {
            if (StringUtils.isBlank(userName)) {
                return Result.<AvatarResponse>error(401, "Authentication is required.");
            }
            String dataUrl = userAvatarRepository.findById(userName)
                    .map(UserServiceImpl::toDataUrl)
                    .orElse(null);
            return Result.success(new AvatarResponse(userName, dataUrl));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Result<AvatarResponse>> saveAvatar(String userName, String dataUrl) {
        return Mono.fromCallable(() -> transactionTemplate.execute(status -> doSaveAvatar(userName, dataUrl)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private Result<AvatarResponse> doSaveAvatar(String userName, String dataUrl) {
        if (StringUtils.isBlank(userName)) {
            return Result.error(401, "Authentication is required.");
        }
        // Blank payload means "delete my picture", matching the dialog's action.
        if (StringUtils.isBlank(dataUrl)) {
            userAvatarRepository.deleteById(userName);
            return Result.success(new AvatarResponse(userName, null));
        }
        Matcher matcher = AVATAR_DATA_URL.matcher(dataUrl);
        if (!matcher.matches()) {
            return Result.error(400, "Avatar must be a base64 png, jpeg or webp data URL.");
        }
        String payload = matcher.group(2);
        if (payload.length() > AVATAR_MAX_BASE64_LENGTH) {
            return Result.error(413, "Avatar is too large. Upload a 256x256 image.");
        }

        UserAvatarEntity avatar = userAvatarRepository.findById(userName)
                .orElseGet(() -> {
                    UserAvatarEntity created = new UserAvatarEntity();
                    created.setUsername(userName);
                    return created;
                });
        avatar.setContentType("image/" + matcher.group(1));
        avatar.setData(payload);
        avatar.setUpdatedAt(new Timestamp(System.currentTimeMillis()));
        userAvatarRepository.save(avatar);
        return Result.success(new AvatarResponse(userName, toDataUrl(avatar)));
    }

    /**
     * Rebuilds the data URL the browser sent: the row keeps the MIME type and
     * the bare payload apart, so the {@code data:} scheme has to be put back.
     * Without it the value is a relative URL, the img request 404s and the
     * header silently falls back to the initials.
     */
    private static String toDataUrl(UserAvatarEntity avatar) {
        if (avatar.getData() == null) {
            return null;
        }
        String contentType = StringUtils.isBlank(avatar.getContentType()) ? "image/jpeg" : avatar.getContentType();
        return "data:" + contentType + ";base64," + avatar.getData();
    }

    protected Result<RegisterAdminResponse> doRegisterAdmin(String userName, String role) {
        if (StringUtils.isBlank(userName)) {
            return Result.error(400, "Username is required");
        }
        if (userEntityRepository.findByUsername(userName).isPresent()) {
            return Result.error(409, "User already exists: " + userName);
        }

        String generatedPassword = generateFirstPassword();
        log.info("Registering admin {} | first password {} (masked)", userName,
                PasswordMasker.maskPassword(generatedPassword));

        User user = new User();
        user.setUsername(userName);
        user.setPlainTextPassword(generatedPassword);
        user.setRole(role);
        user.setIsActive(true);
        user.setMustChangePassword(true);

        UserEntity saved = createNewUser(user);

        RegisterAdminResponse response = new RegisterAdminResponse();
        response.setUserName(saved.getUsername());
        response.setPassword(generatedPassword); // plaintext: returned exactly once
        response.setRole(saved.getRole());
        return success(response);
    }

    /**
     * Recover a user stuck in the first-login flow (e.g. the password-change
     * ticket expired and the first password is no longer known): issue a fresh
     * first password and re-arm the must-change-password requirement. The new
     * password is returned in plaintext exactly once, like registration.
     */
    protected Result<RegisterAdminResponse> doResetChangeTicket(String userName) {
        if (StringUtils.isBlank(userName)) {
            return Result.error(400, "Username is required");
        }

        return userEntityRepository.findByUsername(userName)
                .map(existing -> {
                    String generatedPassword = generateFirstPassword();
                    existing.setPassword(passwordEncoder.encode(generatedPassword));
                    existing.setMustChangePassword(true);
                    userEntityRepository.save(existing);

                    log.info("Change ticket reset for user {} | new first password {} (masked)", userName,
                            PasswordMasker.maskPassword(generatedPassword));

                    RegisterAdminResponse response = new RegisterAdminResponse();
                    response.setUserName(existing.getUsername());
                    response.setPassword(generatedPassword); // plaintext: returned exactly once
                    response.setRole(existing.getRole());
                    return success(response);
                })
                .orElse(Result.error(404, "User not found: " + userName));
    }

    private static final Pattern SIX_DIGITS = Pattern.compile("^\\d{6}$");

    @Override
    public Mono<Result<SuperAdminPassChangeResponse>> requestAdminPasswordChange(String userName) {
        return Mono.fromCallable(() -> doRequestAdminPasswordChange(userName))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Result<SuperAdminResetPasswordResponse>> resetAdminPassword(SuperAdminResetPasswordRequest request) {
        return Mono.fromCallable(() -> transactionTemplate.execute(status -> doResetAdminPassword(request)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Step 1 of the local admin password change: mail a one-time code and hand
     * back the ticket that redeems it.
     *
     * The ticket goes to the terminal and the code to the mailbox, so neither
     * channel alone can rewrite a password. The send is synchronous on purpose:
     * an operator waiting on a 60-second window has to learn about a failed
     * delivery now, not from a log line after the code never arrives. No ticket
     * is stored unless the provider accepted the message, and nothing is
     * dispatched for an unknown or non-admin account.
     */
    protected Result<SuperAdminPassChangeResponse> doRequestAdminPasswordChange(String userName) {
        if (StringUtils.isBlank(userName)) {
            return Result.error(400, "Username is required");
        }
        if (!mailSenderService.isConfigured() || StringUtils.isBlank(otpRecipient)) {
            return Result.error(503, "Admin password change is not configured: SMTP credentials "
                    + "or the OTP recipient are missing.");
        }

        // findByUsername carries @Lock(PESSIMISTIC_WRITE), which Hibernate refuses
        // outside a transaction ("Query requires transaction be in progress"). The
        // lock is scoped to this read only: the SMTP send below stays outside the
        // transaction, so a 10-second mail timeout can never hold a row lock.
        Optional<UserEntity> account = transactionTemplate.execute(
                status -> userEntityRepository.findByUsername(userName));
        if (account.isEmpty()) {
            return Result.error(404, "User not found: " + userName);
        }
        if (!isAdminRole(account.get())) {
            return Result.error(403, "Only an administrator account can be changed through this endpoint.");
        }

        long cooldown = ticketStore.secondsUntilReissueAllowed(userName);
        if (cooldown > 0) {
            return Result.error(429, "Wait " + cooldown + " seconds before requesting another code.");
        }

        String otp = String.format("%06d", secureRandom.nextInt(1_000_000));
        int ttlSeconds = ticketStore.getTtlSeconds();
        String maskedRecipient = MailSenderService.mask(otpRecipient);

        long startedAt = System.nanoTime();
        MailSendResult sent = mailSenderService.sendBlocking(
                mailTemplates.adminOtp(userName, otp, ttlSeconds, otpRecipient, StringUtils.trimToNull(otpReplyTo)));
        long tookMillis = (System.nanoTime() - startedAt) / 1_000_000;
        if (sent != MailSendResult.SENT) {
            // Nothing stored: an undeliverable code must not leave a live ticket behind.
            return Result.error(502, "The code could not be emailed to " + maskedRecipient + ": "
                    + mailFailureReason(sent));
        }

        String ticket = UUID.randomUUID().toString();
        ticketStore.put(ticket, userName, AdminPassChangeTicketStore.hashOtp(otp));
        log.info("Admin password change code dispatched for [{}] to [{}] in {}ms ({})", userName, maskedRecipient,
                tookMillis, sent);

        SuperAdminPassChangeResponse response = new SuperAdminPassChangeResponse();
        response.setUserName(userName);
        response.setStatus("OTP_SENT");
        response.setMessage("A 6-digit code was sent to " + maskedRecipient + ". It expires in " + ttlSeconds
                + " seconds. POST /resetPassword with the code and this ticket.");
        response.setTicketReset(ticket);
        response.setExpiresInSeconds(ttlSeconds);
        response.setRecipient(maskedRecipient);
        return success(response);
    }

    /**
     * Step 2: redeem the ticket and install the new password.
     *
     * The order is deliberate. Shape checks run before anything is read, so a
     * malformed request never touches the store or the database; the ticket is
     * validated before the code, which is what keeps a wrong code from being
     * reported as an expired ticket; and the code is compared before the ticket
     * is burned, so two mistypes still leave a chance to finish. A validated
     * ticket is consumed before the write even when a later check fails - a
     * password attempt is not replayable.
     */
    protected Result<SuperAdminResetPasswordResponse> doResetAdminPassword(SuperAdminResetPasswordRequest request) {
        if (request == null || StringUtils.isAnyBlank(request.getUserName(), request.getTicketReset(),
                request.getOtp(), request.getNewPassword(), request.getConfirmPassword())) {
            return Result.error(400, "Username, ticket, code, new password and confirmation are required");
        }
        String userName = request.getUserName();
        if (!SIX_DIGITS.matcher(request.getOtp()).matches()) {
            return Result.error(400, "The code must be 6 digits");
        }
        if (request.getNewPassword().length() < 8) {
            return Result.error(400, "New password must be at least 8 characters");
        }
        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            return Result.error(400, "The two passwords do not match");
        }

        if (!ticketStore.hasLiveTicket(request.getTicketReset(), userName)) {
            return Result.error(401, "Invalid or expired reset ticket. Trigger /passChangeRequest again.");
        }
        if (!ticketStore.matchesOtp(request.getTicketReset(), userName, request.getOtp())) {
            ticketStore.recordOtpFailure(request.getTicketReset());
            return Result.error(403, "The code is not valid.");
        }
        if (!ticketStore.consume(request.getTicketReset(), userName)) {
            return Result.error(401, "Invalid or expired reset ticket. Trigger /passChangeRequest again.");
        }

        Optional<UserEntity> found = userEntityRepository.findByUsername(userName);
        if (found.isEmpty()) {
            return Result.error(404, "User not found: " + userName);
        }
        UserEntity existing = found.get();
        // The endpoint writes a password for a username taken from the body, so
        // the role gate is the only thing standing between it and being a
        // generic password writer - the hazard /api/v1/user/changePassword has.
        if (!isAdminRole(existing)) {
            return Result.error(403, "Only an administrator account can be changed through this endpoint.");
        }
        if (passwordEncoder.matches(request.getNewPassword(), existing.getPassword())) {
            return Result.error(400, "The new password must differ from the current one");
        }

        existing.setPassword(passwordEncoder.encode(request.getNewPassword()));
        // The operator chose this secret directly, so the forced first-login
        // change no longer applies.
        existing.setMustChangePassword(false);
        userEntityRepository.save(existing);

        log.info("Admin password changed for user: {} via local OTP flow", userName);

        SuperAdminResetPasswordResponse response = new SuperAdminResetPasswordResponse();
        response.setUserName(existing.getUsername());
        response.setChanged(true);
        response.setMessage("Password changed successfully");
        return success(response);
    }

    /**
     * Whether the account is an administrator for this endpoint's purposes.
     *
     * <p>
     * Role values are free-text in the column ("Admin", "Badminton_Admin", and the
     * UserType names), compared case-insensitively because stored rows have drifted
     * in casing; the list mirrors the gateway's admin authorities.
     *
     * <p>
     * The WHOLE role set is consulted, not only {@code user_tbl.role}. An account
     * can now be granted Admin as a secondary role, and this gate is what stops the
     * endpoint being a generic password writer for anybody else - checking one
     * column would refuse an administrator who legitimately is one.
     */
    private boolean isAdminRole(UserEntity account) {
        if (account == null || StringUtils.isBlank(allowedRolesCsv)) {
            return false;
        }
        List<String> held = accountRoleService.rolesOf(account.getUserId(), account.getRole());
        for (String allowed : allowedRolesCsv.split(",")) {
            String wanted = allowed.trim();
            if (wanted.isEmpty()) {
                continue;
            }
            for (String role : held) {
                if (role != null && role.trim().equalsIgnoreCase(wanted)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Operator-facing reason for a failed send, without leaking SMTP internals. */
    private static String mailFailureReason(MailSendResult result) {
        return switch (result) {
            case NOT_CONFIGURED -> "SMTP is not configured on this server.";
            case AUTH_FAILED -> "the SMTP server rejected the credentials (Gmail needs an app password).";
            case UNREACHABLE -> "the server could not reach the SMTP host (check outbound port 587).";
            case RELAY_DENIED -> "the provider refused to relay for this sender address.";
            case TIMEOUT -> "the SMTP server timed out.";
            default -> "the mail stack reported a failure; see the service log.";
        };
    }

    protected Result<ChangePasswordResponse> doChangePassword(ChangePasswordRequest request) {
        if (request == null || StringUtils.isBlank(request.getUserName())
                || StringUtils.isBlank(request.getEncryptedPassword())) {
            return Result.error(400, "Username and encrypted password are required");
        }

        String decryptedPassword = rsaClient.decrypt(request.getEncryptedPassword());
        if (StringUtils.isBlank(decryptedPassword) || decryptedPassword.length() < 8) {
            return Result.error(400, "New password must be at least 8 characters");
        }

        return userEntityRepository.findByUsername(request.getUserName())
                .map(existing -> {
                    existing.setPassword(passwordEncoder.encode(decryptedPassword));
                    existing.setMustChangePassword(false);
                    userEntityRepository.save(existing);

                    log.info("Password changed for user: {}", existing.getUsername());

                    ChangePasswordResponse response = new ChangePasswordResponse();
                    response.setUserName(existing.getUsername());
                    response.setChanged(true);
                    response.setMessage("Change password successfully");
                    return success(response);
                })
                .orElse(Result.error(404, "User not found: " + request.getUserName()));
    }

    @Override
    public Mono<Result<ChangePasswordResponse>> changeOwnPassword(ChangeOwnPasswordRequest request) {
        return Mono.fromCallable(() -> transactionTemplate.execute(status -> doChangeOwnPassword(request)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Own-password change. The current password is checked against the stored
     * hash before anything is written, so holding a valid token is not enough
     * to take an account over; a wrong current password changes nothing.
     */
    protected Result<ChangePasswordResponse> doChangeOwnPassword(ChangeOwnPasswordRequest request) {
        if (request == null || StringUtils.isBlank(request.getUserName())
                || StringUtils.isBlank(request.getCurrentEncryptedPassword())
                || StringUtils.isBlank(request.getNewEncryptedPassword())) {
            return Result.error(400, "Username, current password and new password are required");
        }

        String current = rsaClient.decrypt(request.getCurrentEncryptedPassword());
        String next = rsaClient.decrypt(request.getNewEncryptedPassword());
        if (StringUtils.isBlank(next) || next.length() < 8) {
            return Result.error(400, "New password must be at least 8 characters");
        }

        return userEntityRepository.findByUsername(request.getUserName())
                .map(existing -> {
                    if (StringUtils.isBlank(current) || !passwordEncoder.matches(current, existing.getPassword())) {
                        return Result.<ChangePasswordResponse>error(403, "Current password is not correct");
                    }
                    if (passwordEncoder.matches(next, existing.getPassword())) {
                        return Result.<ChangePasswordResponse>error(400,
                                "The new password must differ from the current one");
                    }

                    existing.setPassword(passwordEncoder.encode(next));
                    // The account has now chosen its own secret, so the
                    // first-login forced change no longer applies.
                    existing.setMustChangePassword(false);
                    userEntityRepository.save(existing);

                    log.info("Own password changed for user: {}", existing.getUsername());

                    ChangePasswordResponse response = new ChangePasswordResponse();
                    response.setUserName(existing.getUsername());
                    response.setChanged(true);
                    response.setMessage("Change password successfully");
                    return success(response);
                })
                .orElse(Result.error(404, "User not found: " + request.getUserName()));
    }

    /**
     * Generate a first secure password: 16 characters drawn from letters,
     * digits and symbols using SecureRandom.
     */
    private String generateFirstPassword() {
        final String chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%";
        final int length = 16;
        StringBuilder password = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            password.append(chars.charAt(secureRandom.nextInt(chars.length())));
        }
        return password.toString();
    }

    protected Result<CreateUserAuthResponse> doCreateUserAuth(CreateUserAuthRequest request) {
        UserEntity user = userEntityRepository.findByUsername(request.getUserName())
                .orElseGet(() -> {
                    User userModel = new User();
                    userModel.setUsername(request.getUserName());
                    userModel.setRole(UserType.SELLER.name());
                    userModel.setIsActive(true);
                    return createNewUser(userModel);
                });

        UserAuthEntity auth = new UserAuthEntity();
        auth.setUser(user);
        auth.setAuthToken(request.getAuthToken());
        auth.setExpireAt(new java.sql.Timestamp(request.getExpire().getTime()));
        auth.setIsActive(true);
        userAuthEntityRepository.save(auth);

        CreateUserAuthResponse response = new CreateUserAuthResponse();
        response.setSuccess(true);
        return success(response);
    }

    protected Result<UserCreateResponse> doCreateUser(UserCreateRequest request) {
        if (request == null)
            return Result.error(400, "Invalid user request");
        User user = convertUserRegisterToUserModel(request);
        userEntityRepository.findByUsername(user.getUsername())
                .map(existing -> setNewValueForExistUser(existing, user))
                .orElseGet(() -> createNewUser(user));
        return success(buildUserCreateResponse(user));
    }

    protected Result<UserUpdateResponse> doUpdateUser(UserUpdateRequest request) {
        if (request == null || StringUtils.isBlank(request.getUserName())) {
            return Result.error(400, "Username is required for update");
        }

        return userEntityRepository.findByUsername(request.getUserName())
                .map(existingUser -> {
                    String roleBefore = existingUser.getRole();
                    // Update fields except username (username is not allowed to be updated)
                    Stream.of(
                            updatePassword(existingUser, rsaClient.decrypt(request.getEncryptedPassword())),
                            updateFullName(existingUser, request.getFullName()),
                            updateRole(existingUser, request.getRole()),
                            // Never force this back to true. A general profile save
                            // silently reactivating a deactivated account would undo
                            // the one thing an admin can see in the user-management
                            // list, and activation is its own guarded operation.
                            updateIsActive(existingUser, existingUser.getIsActive()),
                            updateProfileLinks(existingUser,
                                    request.getLink() != null ? List.of(request.getLink()) : null))
                            .filter(Objects::nonNull).forEach(updater -> updater.accept(existingUser));

                    userEntityRepository.save(existingUser);

                    // Keep the join table a superset of the column: a new primary
                    // role that was never granted would otherwise stop showing up in
                    // the admin list and be unrevokable. Additive only - a profile
                    // edit must never restore a role an admin revoked.
                    if (StringUtils.isNotBlank(request.getRole())
                            && !StringUtils.equals(roleBefore, existingUser.getRole())) {
                        accountRoleService.mirrorPrimaryRole(existingUser.getUserId(), existingUser.getRole(),
                                "profile-update");
                    }

                    // Build response
                    UserUpdateResponse response = new UserUpdateResponse();
                    response.setUserName(existingUser.getUsername());
                    if (StringUtils.isNotBlank(request.getEncryptedPassword())) {
                        String decryptedPassword = rsaClient.decrypt(request.getEncryptedPassword());
                        response.setPassword(PasswordMasker.maskPassword(decryptedPassword));
                    }
                    response.setFullName(existingUser.getFullName());
                    response.setRole(existingUser.getRole());
                    if (existingUser.getProfiles() != null && !existingUser.getProfiles().isEmpty()) {
                        response.setLink(existingUser.getProfiles().get(0).getProfileLink());
                    }
                    response.setMessage("User updated successfully");
                    response.setSuccess(true);

                    return success(response);
                })
                .orElse(Result.error(404, "User not found: " + request.getUserName()));
    }

    protected Result<UserDeleteResponse> doDeleteUser(UserDeleteRequest request) {
        if (request == null || StringUtils.isBlank(request.getUserId()))
            throw new UserDeleteException(UserErrorEnum.USER_DELETE_ERROR, "invalid");
        User user = new User();
        user.setUserId(request.getUserId());
        user.setUsername(request.getUserName());
        return userEntityRepository.findByUsername(user.getUsername())
                .map(existing -> {
                    // The grants are keyed on user_id, so they have to go with the
                    // row or a recycled id would inherit somebody else's roles.
                    accountRoleService.deleteAllFor(existing.getUserId());
                    userEntityRepository.delete(existing);
                    user.setUsername(existing.getUsername());
                    user.setFullName(existing.getFullName());
                    return success(buildUserDeleteResponse(user));
                })
                .orElseThrow(() -> new UserNotFoundException(user.getUserId()));
    }

    private UserDeleteResponse buildUserDeleteResponse(User user) {
        UserDeleteResponse response = new UserDeleteResponse();
        response.setUserId(user.getUserId());
        response.setDeleted(Boolean.TRUE);
        response.setMessage("User deleted successfully");
        return response;
    }

    private UserCreateResponse buildUserCreateResponse(User user) {
        UserCreateResponse response = new UserCreateResponse();
        response.setUserName(user.getUsername());
        if (StringUtils.isNotBlank(user.getPlainTextPassword())) {
            response.setPassword(PasswordMasker.maskPassword(user.getPlainTextPassword()));
        }
        response.setFullName(user.getFullName());
        if (user.getProfileLinks() != null && !user.getProfileLinks().isEmpty()) {
            response.setLink(user.getProfileLinks().get(0));
        }
        if (Objects.nonNull(user.getRole())) {
            response.setRole(user.getRole());
        }
        return response;
    }

    private User convertUserRegisterToUserModel(UserCreateRequest request) {
        User user = new User();
        user.setUsername(request.getUserName());
        user.setPlainTextPassword(rsaClient.decrypt(request.getEncryptedPassword()));
        user.setFullName(request.getFullName());
        user.setProfileLinks(List.of(request.getLink()));
        user.setRole(request.getRole());
        user.setIsActive(true);
        return user;
    }

    private FoundUserResponse mapToFoundUserResponse(User userModel) {
        FoundUserResponse response = new FoundUserResponse();
        response.setUserName(userModel.getUsername());
        response.setEncodedPassword(userModel.getPassword());
        response.setName(userModel.getFullName());
        response.setRole(userModel.getRole());
        // The gateway turns this list into authorities, so an account that is both
        // SELLER and WRITER authenticates with both. A row whose user_id never made
        // it through (an older caller) still gets its single role back.
        response.setRoles(accountRoleService.rolesOf(userModel.getUserId(), userModel.getRole()));
        response.setActive(userModel.getIsActive() == null ? Boolean.TRUE : userModel.getIsActive());
        response.setMustChangePassword(userModel.getMustChangePassword());
        return response;
    }

    private UserEntity createNewUser(User user) {
        UserEntity newUser = new UserEntity();
        newUser.setUserId(UUID.randomUUID().toString());
        newUser.setUsername(user.getUsername());
        if (StringUtils.isNotBlank(user.getPlainTextPassword())) {
            newUser.setPassword(passwordEncoder.encode(user.getPlainTextPassword()));
        }
        newUser.setFullName(user.getFullName());
        newUser.setRole(user.getRole());
        newUser.setIsActive(user.getIsActive());
        newUser.setMustChangePassword(user.getMustChangePassword());
        if (user.getProfileLinks() != null && !user.getProfileLinks().isEmpty()) {
            List<ProfileEntity> profiles = user.getProfileLinks().stream()
                    .map(link -> {
                        ProfileEntity profile = new ProfileEntity();
                        profile.setProfileLink(link);
                        profile.setProfileType("default");
                        profile.setUser(newUser);
                        return profile;
                    }).toList();
            newUser.setProfiles(profiles);
        }
        UserEntity saved = userEntityRepository.save(newUser);
        // Seed the join table from the primary role so the two stores agree from
        // the account's first moment; without this the admin list would show a
        // seller that no role filter can find.
        accountRoleService.mirrorPrimaryRole(saved.getUserId(), saved.getRole(), "provisioned");
        return saved;
    }

    private UserEntity setNewValueForExistUser(UserEntity existing, User user) {
        Stream.of(
                updateUserName(existing, user.getUsername()),
                updatePassword(existing, user.getPlainTextPassword()),
                updateFullName(existing, user.getFullName()),
                updateRole(existing, user.getRole()),
                updateIsActive(existing, user.getIsActive()),
                updateProfileLinks(existing, user.getProfileLinks())).filter(Objects::nonNull)
                .forEach(updater -> updater.accept(existing));
        return userEntityRepository.save(existing);
    }

    private Consumer<UserEntity> updateUserName(UserEntity u, String v) {
        return StringUtils.isNotBlank(v) && !v.equals(u.getUsername()) ? e -> e.setUsername(v) : null;
    }

    private Consumer<UserEntity> updatePassword(UserEntity u, String v) {
        return StringUtils.isNotBlank(v) && !passwordEncoder.matches(v, u.getPassword())
                ? e -> e.setPassword(passwordEncoder.encode(v))
                : null;
    }

    private Consumer<UserEntity> updateFullName(UserEntity u, String v) {
        return StringUtils.isNotBlank(v) && !v.equals(u.getFullName()) ? e -> e.setFullName(v) : null;
    }

    private Consumer<UserEntity> updateRole(UserEntity u, String v) {
        return StringUtils.isNotBlank(v) && !v.equals(u.getRole()) ? e -> e.setRole(v) : null;
    }

    private Consumer<UserEntity> updateIsActive(UserEntity u, Boolean v) {
        return v != null && !v.equals(u.getIsActive()) ? e -> e.setIsActive(v) : null;
    }

    private Consumer<UserEntity> updateProfileLinks(UserEntity u, List<String> links) {
        if (links != null && !links.isEmpty()) {
            // Check if profiles already exist with the same links (idempotency check)
            List<String> existingLinks = u.getProfiles() != null
                    ? u.getProfiles().stream().map(ProfileEntity::getProfileLink).toList()
                    : List.of();

            // Only update if links are different
            if (existingLinks.equals(links)) {
                return null; // No change needed
            }

            // Clear existing profiles and add new ones
            if (u.getProfiles() != null) {
                u.getProfiles().clear();
            } else {
                u.setProfiles(new ArrayList<>());
            }

            List<ProfileEntity> profiles = links.stream().map(link -> {
                ProfileEntity p = new ProfileEntity();
                p.setProfileLink(link);
                p.setProfileType("default");
                p.setUser(u);
                return p;
            }).collect(Collectors.toCollection(ArrayList::new));

            u.getProfiles().addAll(profiles);
            return e -> {
            };
        }
        return null;
    }
}
