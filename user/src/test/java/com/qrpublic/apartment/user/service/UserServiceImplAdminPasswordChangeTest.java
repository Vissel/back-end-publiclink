package com.qrpublic.apartment.user.service;

import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.request.SuperAdminResetPasswordRequest;
import com.qrpublic.apartment.adapter.user.response.SuperAdminPassChangeResponse;
import com.qrpublic.apartment.adapter.user.response.SuperAdminResetPasswordResponse;
import com.qrpublic.apartment.user.entity.UserEntity;
import com.qrpublic.apartment.user.entity.UserRoleEntity;
import com.qrpublic.apartment.user.mail.MailMessageRequest;
import com.qrpublic.apartment.user.mail.MailSendResult;
import com.qrpublic.apartment.user.mail.MailSenderService;
import com.qrpublic.apartment.user.mail.MailTemplates;
import com.qrpublic.apartment.user.repository.UserEntityRepository;
import com.qrpublic.apartment.user.repository.UserRoleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The two-step admin password change at the place that actually holds the
 * credential.
 *
 * Two properties matter more than the happy path. First, nothing is dispatched
 * or written until the account is known to be an admin, because the payload
 * carries a username - without that gate this would be a generic password
 * writer, which /api/v1/user/changePassword already is. Second, a failed send
 * must surface as an error: the older OTP sender in this codebase returns a
 * session id after swallowing the exception, leaving a human waiting for a code
 * nobody received.
 */
@ExtendWith(MockitoExtension.class)
class UserServiceImplAdminPasswordChangeTest {

    private static final String USERNAME = "admin";
    private static final String USER_ID = "user-id-1";
    private static final String SELLER = "seller01";
    private static final String RECIPIENT = "jelly1512@proton.me";
    private static final String MASKED = "je*******@proton.me";
    private static final String TICKET = "ticket-1";
    private static final String OTP = "287082";
    private static final String NEXT = "newsecret456";
    private static final String STORED_HASH = "stored-hash";
    private static final int TTL = 60;

    @Mock
    private UserEntityRepository userEntityRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private MailSenderService mailSenderService;
    @Mock
    private MailTemplates mailTemplates;
    @Mock
    private AdminPassChangeTicketStore ticketStore;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private UserRoleRepository userRoleRepository;

    private UserServiceImpl service;

    /**
     * Built by hand rather than with @InjectMocks: the service takes its
     * transaction manager through the constructor, and Mockito stops at
     * constructor injection, leaving the @Autowired collaborators null.
     */
    @BeforeEach
    void wireService() {
        service = new UserServiceImpl(transactionManager);
        ReflectionTestUtils.setField(service, "userEntityRepository", userEntityRepository);
        ReflectionTestUtils.setField(service, "passwordEncoder", passwordEncoder);
        ReflectionTestUtils.setField(service, "mailSenderService", mailSenderService);
        ReflectionTestUtils.setField(service, "mailTemplates", mailTemplates);
        ReflectionTestUtils.setField(service, "ticketStore", ticketStore);
        ReflectionTestUtils.setField(service, "otpRecipient", RECIPIENT);
        ReflectionTestUtils.setField(service, "otpReplyTo", "");
        ReflectionTestUtils.setField(service, "allowedRolesCsv", "Admin,Badminton_Admin");
        // A real role service over a mocked grant repository: the admin gate now
        // reads the whole role set, and stubbing the service would have hidden the
        // very lookup this class is about.
        AccountRoleService accountRoleService = new AccountRoleService();
        ReflectionTestUtils.setField(accountRoleService, "roleRepository", userRoleRepository);
        ReflectionTestUtils.setField(service, "accountRoleService", accountRoleService);
    }

    /**
     * Everything step 1 needs on the happy path. Lenient because the rejection
     * tests deliberately stop before the send, and a strict stub there would
     * fail for the wrong reason - the per-test stubs below stay strict.
     */
    private void mailAndTicketAreReady() {
        lenient().when(mailSenderService.isConfigured()).thenReturn(true);
        lenient().when(ticketStore.getTtlSeconds()).thenReturn(TTL);
        lenient().when(mailTemplates.adminOtp(anyString(), anyString(), anyInt(), anyString(), isNull()))
                .thenReturn(MailMessageRequest.builder().to(RECIPIENT).build());
        lenient().when(mailSenderService.sendBlocking(any())).thenReturn(MailSendResult.SENT);
        lenient().when(ticketStore.secondsUntilReissueAllowed(anyString())).thenReturn(0L);
    }

    private void storedAccount(String role) {
        UserEntity existing = new UserEntity();
        existing.setUserId(USER_ID);
        existing.setUsername(USERNAME);
        existing.setPassword(STORED_HASH);
        existing.setRole(role);
        existing.setMustChangePassword(true);
        when(userEntityRepository.findByUsername(USERNAME)).thenReturn(Optional.of(existing));
    }

    private SuperAdminResetPasswordRequest resetRequest(String otp, String newPassword, String confirm) {
        SuperAdminResetPasswordRequest request = new SuperAdminResetPasswordRequest();
        request.setUserName(USERNAME);
        request.setTicketReset(TICKET);
        request.setOtp(otp);
        request.setNewPassword(newPassword);
        request.setConfirmPassword(confirm);
        return request;
    }

    // ── step 1: request the code ────────────────────────────────────────────

    @Test
    void mailsTheCodeAndHandsOutTheTicketInReturn() {
        mailAndTicketAreReady();
        storedAccount("Admin");

        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(USERNAME);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getData().getStatus()).isEqualTo("OTP_SENT");
        assertThat(result.getData().getTicketReset()).isNotBlank();
        assertThat(result.getData().getExpiresInSeconds()).isEqualTo(TTL);
        assertThat(result.getData().getMessage()).contains(MASKED);
        verify(mailTemplates).adminOtp(eq(USERNAME), anyString(), eq(TTL), eq(RECIPIENT), isNull());
    }

    /**
     * Regression for the 2026-12 production 500: findByUsername is declared with
     * @Lock(PESSIMISTIC_WRITE), and Hibernate refuses a pessimistic lock outside a
     * transaction. The read must open one, and it must close before the blocking
     * SMTP call so a slow provider never holds the user row.
     */
    @Test
    void theLockedReadRunsInATransactionThatEndsBeforeTheMailSend() {
        mailAndTicketAreReady();
        storedAccount("Admin");

        service.doRequestAdminPasswordChange(USERNAME);

        InOrder order = inOrder(transactionManager, mailSenderService);
        order.verify(transactionManager).getTransaction(any());
        order.verify(transactionManager).commit(any());
        order.verify(mailSenderService).sendBlocking(any());
    }

    @Test
    void theStoredCodeIsADigestNotTheMessageThatWasSent() {
        mailAndTicketAreReady();
        storedAccount("Admin");

        service.doRequestAdminPasswordChange(USERNAME);

        ArgumentCaptor<String> digest = ArgumentCaptor.forClass(String.class);
        verify(ticketStore).put(anyString(), eq(USERNAME), digest.capture());
        assertThat(digest.getValue()).hasSize(64);
    }

    @Test
    void aResponseBodyNeverCarriesTheRawMailboxAddress() {
        mailAndTicketAreReady();
        storedAccount("Admin");

        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(USERNAME);

        assertThat(result.getData().getRecipient()).isEqualTo(MASKED);
        assertThat(result.getData().getMessage()).doesNotContain(RECIPIENT);
    }

    @Test
    void anUndeliverableCodeFailsLoudlyAndStoresNothing() {
        mailAndTicketAreReady();
        storedAccount("Admin");
        when(mailSenderService.sendBlocking(any())).thenReturn(MailSendResult.AUTH_FAILED);

        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(USERNAME);

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getErrorCode()).isEqualTo(502);
        assertThat(result.getErrorMessage()).contains(MASKED).contains("credentials");
        verify(ticketStore, never()).put(anyString(), anyString(), anyString());
    }

    @Test
    void anUnreachableProviderIsReportedSeparatelyFromBadCredentials() {
        mailAndTicketAreReady();
        storedAccount("Admin");
        when(mailSenderService.sendBlocking(any())).thenReturn(MailSendResult.UNREACHABLE);

        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(USERNAME);

        assertThat(result.getErrorCode()).isEqualTo(502);
        assertThat(result.getErrorMessage()).contains("outbound port 587");
    }

    @Test
    void missingSmtpConfigurationIsRefusedBeforeAnyDatabaseRead() {
        when(mailSenderService.isConfigured()).thenReturn(false);

        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(USERNAME);

        assertThat(result.getErrorCode()).isEqualTo(503);
        verify(userEntityRepository, never()).findByUsername(anyString());
        verify(mailSenderService, never()).sendBlocking(any());
    }

    @Test
    void missingRecipientIsAlsoNotConfigured() {
        ReflectionTestUtils.setField(service, "otpRecipient", "");
        when(mailSenderService.isConfigured()).thenReturn(true);

        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(USERNAME);

        assertThat(result.getErrorCode()).isEqualTo(503);
    }

    @Test
    void unknownAccountGetsNoEmail() {
        mailAndTicketAreReady();
        when(userEntityRepository.findByUsername(USERNAME)).thenReturn(Optional.empty());

        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(USERNAME);

        assertThat(result.getErrorCode()).isEqualTo(404);
        verify(mailSenderService, never()).sendBlocking(any());
    }

    @Test
    void aNonAdminAccountGetsNoEmail() {
        mailAndTicketAreReady();
        storedAccount("SELLER");

        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(USERNAME);

        assertThat(result.getErrorCode()).isEqualTo(403);
        verify(mailSenderService, never()).sendBlocking(any());
    }

    /**
     * Multi-role makes the primary column an incomplete answer.
     *
     * A seller who was granted Admin as a secondary role IS an administrator, and
     * gating on {@code user_tbl.role} alone would refuse them this endpoint while
     * the gateway still lets them through every admin route. The reverse case above
     * is what keeps it from becoming a generic password writer.
     */
    @Test
    void anAdminGrantedAsASecondaryRoleIsStillRecognised() {
        mailAndTicketAreReady();
        storedAccount("SELLER");
        when(userRoleRepository.findByUserId(USER_ID))
                .thenReturn(List.of(new UserRoleEntity(USER_ID, "Admin", "thachnnn")));

        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(USERNAME);

        assertThat(result.isSuccess()).isTrue();
        verify(mailSenderService).sendBlocking(any());
    }

    @Test
    void aRequestInsideTheCooldownIsRejectedWithoutSending() {
        mailAndTicketAreReady();
        storedAccount("Admin");
        when(ticketStore.secondsUntilReissueAllowed(USERNAME)).thenReturn(7L);

        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(USERNAME);

        assertThat(result.getErrorCode()).isEqualTo(429);
        assertThat(result.getErrorMessage()).contains("7");
        verify(mailSenderService, never()).sendBlocking(any());
    }

    @Test
    void blankUsernameIsRejectedBeforeTheConfigurationCheck() {
        Result<SuperAdminPassChangeResponse> result = service.doRequestAdminPasswordChange(" ");

        assertThat(result.getErrorCode()).isEqualTo(400);
        verify(mailSenderService, never()).isConfigured();
    }

    // ── step 2: redeem the code ─────────────────────────────────────────────

    @Test
    void redeemingTheTicketInstallsTheNewPassword() {
        redeemableTicket();
        storedAccount("Admin");
        when(passwordEncoder.matches(NEXT, STORED_HASH)).thenReturn(false);
        when(passwordEncoder.encode(NEXT)).thenReturn("new-hash");

        Result<SuperAdminResetPasswordResponse> result = service
                .doResetAdminPassword(resetRequest(OTP, NEXT, NEXT));

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getData().isChanged()).isTrue();
        assertThat(result.getData().getUserName()).isEqualTo(USERNAME);
        verify(userEntityRepository).save(any(UserEntity.class));
    }

    /**
     * The account stops being a forced-change one once the operator picked the
     * secret.
     */
    @Test
    void aSuccessfulResetEndsTheForcedFirstLoginChange() {
        redeemableTicket();
        storedAccount("Admin");
        when(passwordEncoder.matches(NEXT, STORED_HASH)).thenReturn(false);
        when(passwordEncoder.encode(NEXT)).thenReturn("new-hash");

        service.doResetAdminPassword(resetRequest(OTP, NEXT, NEXT));

        ArgumentCaptor<UserEntity> saved = ArgumentCaptor.forClass(UserEntity.class);
        verify(userEntityRepository).save(saved.capture());
        assertThat(saved.getValue().getPassword()).isEqualTo("new-hash");
        assertThat(saved.getValue().getMustChangePassword()).isFalse();
    }

    @Test
    void aWrongCodeChangesNothingButCountsAgainstTheTicket() {
        redeemableTicket();
        when(ticketStore.matchesOtp(TICKET, USERNAME, OTP)).thenReturn(false);

        Result<SuperAdminResetPasswordResponse> result = service.doResetAdminPassword(resetRequest(OTP, NEXT, NEXT));

        assertThat(result.getErrorCode()).isEqualTo(403);
        assertThat(result.getErrorMessage()).isEqualTo("The code is not valid.");
        verify(ticketStore).recordOtpFailure(TICKET);
        verify(ticketStore, never()).consume(anyString(), anyString());
        verify(userEntityRepository, never()).save(any(UserEntity.class));
    }

    @Test
    void anUnknownOrExpiredTicketIsNotReportedAsAWrongCode() {
        when(ticketStore.hasLiveTicket(TICKET, USERNAME)).thenReturn(false);

        Result<SuperAdminResetPasswordResponse> result = service.doResetAdminPassword(resetRequest(OTP, NEXT, NEXT));

        assertThat(result.getErrorCode()).isEqualTo(401);
        assertThat(result.getErrorMessage()).contains("/passChangeRequest");
        verify(ticketStore, never()).matchesOtp(anyString(), anyString(), anyString());
        verify(ticketStore, never()).recordOtpFailure(anyString());
    }

    @Test
    void theTicketIsConsumedExactlyOnceEvenOnASuccessfulReset() {
        redeemableTicket();
        storedAccount("Admin");
        when(passwordEncoder.matches(NEXT, STORED_HASH)).thenReturn(false);
        when(passwordEncoder.encode(NEXT)).thenReturn("new-hash");

        service.doResetAdminPassword(resetRequest(OTP, NEXT, NEXT));

        verify(ticketStore).consume(TICKET, USERNAME);
    }

    @Test
    void aLostRaceOnConsumeLeavesThePasswordAlone() {
        redeemableTicket();
        when(ticketStore.consume(TICKET, USERNAME)).thenReturn(false);

        Result<SuperAdminResetPasswordResponse> result = service.doResetAdminPassword(resetRequest(OTP, NEXT, NEXT));

        assertThat(result.getErrorCode()).isEqualTo(401);
        verify(userEntityRepository, never()).findByUsername(anyString());
        verify(userEntityRepository, never()).save(any(UserEntity.class));
    }

    @Test
    void aSellerTicketCannotBeRedeemedEvenWithTheRightCode() {
        // A ticket issued before a role change must not survive as a write path.
        redeemableTicket();
        storedAccount("BUYER");

        Result<SuperAdminResetPasswordResponse> result = service.doResetAdminPassword(resetRequest(OTP, NEXT, NEXT));

        assertThat(result.getErrorCode()).isEqualTo(403);
        verify(userEntityRepository, never()).save(any(UserEntity.class));
    }

    @Test
    void mismatchedConfirmationIsCaughtBeforeTheTicketIsTouched() {
        Result<SuperAdminResetPasswordResponse> result = service
                .doResetAdminPassword(resetRequest(OTP, NEXT, "different456"));

        assertThat(result.getErrorCode()).isEqualTo(400);
        assertThat(result.getErrorMessage()).contains("do not match");
        verify(ticketStore, never()).hasLiveTicket(anyString(), anyString());
        verify(ticketStore, never()).consume(anyString(), anyString());
    }

    @Test
    void aShortPasswordIsRejectedBeforeTheTicketIsBurned() {
        Result<SuperAdminResetPasswordResponse> result = service
                .doResetAdminPassword(resetRequest(OTP, "short", "short"));

        assertThat(result.getErrorCode()).isEqualTo(400);
        assertThat(result.getErrorMessage()).contains("at least 8 characters");
        verify(ticketStore, never()).consume(anyString(), anyString());
    }

    @Test
    void aNonNumericCodeIsRejectedOnShapeAlone() {
        Result<SuperAdminResetPasswordResponse> result = service
                .doResetAdminPassword(resetRequest("12345", NEXT, NEXT));

        assertThat(result.getErrorCode()).isEqualTo(400);
        assertThat(result.getErrorMessage()).contains("6 digits");
        verify(ticketStore, never()).hasLiveTicket(anyString(), anyString());
    }

    @Test
    void reusingTheCurrentPasswordIsRefused() {
        redeemableTicket();
        storedAccount("Admin");
        when(passwordEncoder.matches(NEXT, STORED_HASH)).thenReturn(true);

        Result<SuperAdminResetPasswordResponse> result = service.doResetAdminPassword(resetRequest(OTP, NEXT, NEXT));

        assertThat(result.getErrorCode()).isEqualTo(400);
        assertThat(result.getErrorMessage()).contains("differ from the current one");
        verify(userEntityRepository, never()).save(any(UserEntity.class));
    }

    @Test
    void aDeletedAccountCannotRedeemAValidTicket() {
        redeemableTicket();
        when(userEntityRepository.findByUsername(USERNAME)).thenReturn(Optional.empty());

        Result<SuperAdminResetPasswordResponse> result = service.doResetAdminPassword(resetRequest(OTP, NEXT, NEXT));

        assertThat(result.getErrorCode()).isEqualTo(404);
        verify(userEntityRepository, never()).save(any(UserEntity.class));
    }

    @Test
    void aMissingFieldIsRejectedWithoutTouchingAnything() {
        SuperAdminResetPasswordRequest blank = resetRequest(OTP, NEXT, null);
        blank.setTicketReset(null);

        Result<SuperAdminResetPasswordResponse> result = service.doResetAdminPassword(blank);

        assertThat(result.getErrorCode()).isEqualTo(400);
        verify(ticketStore, never()).hasLiveTicket(anyString(), anyString());
    }

    /** Ticket live, code matching, ready to be consumed. */
    private void redeemableTicket() {
        when(ticketStore.hasLiveTicket(TICKET, USERNAME)).thenReturn(true);
        lenient().when(ticketStore.matchesOtp(TICKET, USERNAME, OTP)).thenReturn(true);
        lenient().when(ticketStore.consume(TICKET, USERNAME)).thenReturn(true);
    }
}
