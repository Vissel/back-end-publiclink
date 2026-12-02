package com.qrpublic.apartment.user.mail;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * The transport contract every mail feature in this module relies on, tested
 * once here instead of re-tested per feature.
 *
 * The point of the exercise is the failure taxonomy: a caller must be able to
 * tell "SMTP is not configured" from "the provider refused to relay", because
 * the older senders in this codebase swallow the exception and report success,
 * which leaves a human waiting for a code that will never arrive. Equally, no
 * mail-stack exception may escape sendBlocking.
 */
@ExtendWith(MockitoExtension.class)
class MailSenderServiceTest {

    private static final Session SESSION = Session.getInstance(new Properties());

    private static final String FROM = "jadenguyen916@gmail.com";
    private static final String PASSWORD = "app-password";
    private static final String RECIPIENT = "jellyNg0701@proton.me";
    private static final String MODULE_REPLY_TO = "support@share-link.top";

    @Mock
    private JavaMailSender mailSender;

    private MailSenderService service;

    @BeforeEach
    void wireService() {
        service = new MailSenderService();
        ReflectionTestUtils.setField(service, "mailSender", mailSender);
        ReflectionTestUtils.setField(service, "from", FROM);
        ReflectionTestUtils.setField(service, "mailPassword", PASSWORD);
        ReflectionTestUtils.setField(service, "defaultReplyTo", MODULE_REPLY_TO);
        lenient().when(mailSender.createMimeMessage()).thenAnswer(invocation -> new MimeMessage(SESSION));
    }

    private MailMessageRequest request(String replyTo) {
        return MailMessageRequest.builder()
                .to(RECIPIENT)
                .subject("Admin password change code")
                .text("Code: 123456")
                .replyTo(replyTo)
                .build();
    }

    private MimeMessage capturedMessage() {
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        org.mockito.Mockito.verify(mailSender).send(captor.capture());
        return captor.getValue();
    }

    @Test
    void sendsWithModuleFromRecipientSubjectAndBody() throws Exception {
        assertThat(service.sendBlocking(request(null))).isEqualTo(MailSendResult.SENT);

        MimeMessage sent = capturedMessage();
        assertThat(sent.getFrom()[0].toString()).isEqualTo(FROM);
        assertThat(sent.getAllRecipients()[0].toString()).isEqualTo(RECIPIENT);
        assertThat(sent.getSubject()).isEqualTo("Admin password change code");
        assertThat(sent.getContent()).isEqualTo("Code: 123456");
    }

    @Test
    void featureReplyToWinsOverTheModuleDefault() throws Exception {
        service.sendBlocking(request("operator@share-link.top"));

        assertThat(capturedMessage().getReplyTo()[0].toString()).isEqualTo("operator@share-link.top");
    }

    @Test
    void missingFeatureReplyToFallsBackToTheModuleDefault() throws Exception {
        service.sendBlocking(request(null));

        assertThat(capturedMessage().getReplyTo()[0].toString()).isEqualTo(MODULE_REPLY_TO);
    }

    @Test
    void rejectedLoginIsReportedAsAuthFailed() {
        doThrow(new MailAuthenticationException("535-5.7.8 Username and Password not accepted"))
                .when(mailSender).send(any(MimeMessage.class));

        assertThat(service.sendBlocking(request(null))).isEqualTo(MailSendResult.AUTH_FAILED);
    }

    @Test
    void unreachableHostWrappedByTheStackIsStillClassified() {
        // The realistic shape: Spring wraps the socket failure in MailSendException.
        doThrow(new MailSendException("Could not connect to SMTP host: smtp.gmail.com, port: 587"))
                .when(mailSender).send(any(MimeMessage.class));

        assertThat(service.sendBlocking(request(null))).isEqualTo(MailSendResult.UNREACHABLE);
    }

    @Test
    void socketCauseBelowAwrappedRuntimeExceptionIsUnreachable() {
        doThrow(new RuntimeException("send blew up", new UnknownHostException("smtp.gmail.com")))
                .when(mailSender).send(any(MimeMessage.class));

        assertThat(service.sendBlocking(request(null))).isEqualTo(MailSendResult.UNREACHABLE);
    }

    @Test
    void providerRefusalToSendForThisSenderIsRelayDenied() {
        doThrow(new MailSendException("550 5.7.1 unsolicited mail, not permitted to relay"))
                .when(mailSender).send(any(MimeMessage.class));

        assertThat(service.sendBlocking(request(null))).isEqualTo(MailSendResult.RELAY_DENIED);
    }

    @Test
    void readTimeoutIsItsOwnReasonSoAnOperatorCanRaiseTheTtl() {
        doThrow(new MailSendException("Read timed out")).when(mailSender).send(any(MimeMessage.class));

        assertThat(service.sendBlocking(request(null))).isEqualTo(MailSendResult.TIMEOUT);
    }

    @Test
    void socketTimeoutExceptionMapsToTimeout() {
        doThrow(new RuntimeException("timed out", new SocketTimeoutException("connect timed out")))
                .when(mailSender).send(any(MimeMessage.class));

        assertThat(service.sendBlocking(request(null))).isEqualTo(MailSendResult.TIMEOUT);
    }

    @Test
    void nothingThrownByTheMailStackEscapesSendBlocking() {
        doThrow(new IllegalStateException("unexpected")).when(mailSender).send(any(MimeMessage.class));

        assertThat(service.sendBlocking(request(null))).isEqualTo(MailSendResult.FAILED);
    }

    @Test
    void incompleteRequestIsRefusedWithoutTouchingTheProvider() {
        assertThat(service.sendBlocking(null)).isEqualTo(MailSendResult.FAILED);
        assertThat(service.sendBlocking(MailMessageRequest.builder().subject("x").build()))
                .isEqualTo(MailSendResult.FAILED);
        assertThat(service.sendBlocking(MailMessageRequest.builder().to(RECIPIENT).build()))
                .isEqualTo(MailSendResult.FAILED);
    }

    @Test
    void missingSenderBeanIsNotConfiguredRatherThanAFailure() {
        ReflectionTestUtils.setField(service, "mailSender", null);

        assertThat(service.isConfigured()).isFalse();
        assertThat(service.sendBlocking(request(null))).isEqualTo(MailSendResult.NOT_CONFIGURED);
    }

    @Test
    void blankIdentityOrCredentialIsNotConfigured() {
        ReflectionTestUtils.setField(service, "from", " ");
        assertThat(service.isConfigured()).isFalse();

        ReflectionTestUtils.setField(service, "from", FROM);
        ReflectionTestUtils.setField(service, "mailPassword", "");
        assertThat(service.isConfigured()).isFalse();
        assertThat(service.sendBlocking(request(null))).isEqualTo(MailSendResult.NOT_CONFIGURED);
    }

    @Test
    void reactiveSendResolvesToTheSameResult() {
        assertThat(service.send(request(null)).block()).isEqualTo(MailSendResult.SENT);
    }

    @Test
    void maskHidesMostOfTheLocalPartAndKeepsTheDomain() {
        assertThat(MailSenderService.mask(RECIPIENT)).isEqualTo("je*********@proton.me");
        assertThat(MailSenderService.mask("a@b.c")).isEqualTo("a@b.c");
        assertThat(MailSenderService.mask("ab@b.c")).isEqualTo("a*@b.c");
        assertThat(MailSenderService.mask("no-at-sign")).isEqualTo("no********");
        assertThat(MailSenderService.mask(null)).isEmpty();
        assertThat(MailSenderService.mask("  ")).isEmpty();
    }
}
