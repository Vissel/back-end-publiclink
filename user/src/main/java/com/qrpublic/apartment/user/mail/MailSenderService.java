package com.qrpublic.apartment.user.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;

/**
 * The user module's single SMTP boundary: transport only.
 *
 * It knows nothing about any feature - no subject text, no recipient property,
 * no TTL. A feature builds a {@link MailMessageRequest} (usually through
 * {@link MailTemplates}) and branches on {@link MailSendResult}. Keeping the
 * layer that narrow is what makes the second mail feature cost one template
 * method instead of a new sender, a new configuration block and a new
 * blocking-call mistake.
 *
 * Two hazards this class absorbs for every caller:
 * <ul>
 * <li>JavaMail is blocking while this module is WebFlux. {@link #send} puts the
 * call on the elastic scheduler once, so no feature has to remember it.</li>
 * <li>Nothing thrown by the mail stack escapes {@link #sendBlocking}: every
 * failure surfaces as a classified result, which is how a caller can tell
 * "SMTP is not configured" from "the provider refused to relay" instead of
 * reporting success for a message that never left the box.</li>
 * </ul>
 */
@Slf4j
@Component
public class MailSenderService {

    /**
     * Optional by necessity: MailSenderAutoConfiguration only creates the bean
     * when spring.mail.host resolves, so a deployment without mail must still
     * boot and then report NOT_CONFIGURED on use.
     */
    @Autowired(required = false)
    private JavaMailSender mailSender;

    /**
     * From must be the authenticated SMTP identity - Gmail and Proton both
     * reject or rewrite anything else - so it defaults to MAIL_USERNAME.
     */
    @Value("${mail.from:${MAIL_USERNAME:}}")
    private String from;

    @Value("${spring.mail.password:}")
    private String mailPassword;

    /** Module-wide Reply-To, used when a request leaves its own null. */
    @Value("${mail.reply-to:${MAIL_USERNAME:}}")
    private String defaultReplyTo;

    /** Whether a send could actually succeed right now. */
    public boolean isConfigured() {
        return mailSender != null && StringUtils.isNotBlank(from) && StringUtils.isNotBlank(mailPassword);
    }

    /** Reactive form: the blocking send runs on the elastic scheduler. */
    public Mono<MailSendResult> send(MailMessageRequest request) {
        return Mono.fromCallable(() -> sendBlocking(request)).subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Synchronous form, for callers already running on a worker thread that need
     * the answer inline (the admin password change does exactly this, because an
     * operator waiting on a 60-second ticket cannot learn about a failed send
     * from a log line alone).
     *
     * Never throws.
     */
    public MailSendResult sendBlocking(MailMessageRequest request) {
        if (!isConfigured()) {
            log.warn("Mail not configured (sender bean, mail.from or spring.mail.password missing);"
                    + " skipped send to [{}]", request == null ? "unknown" : mask(request.getTo()));
            return MailSendResult.NOT_CONFIGURED;
        }
        if (request == null || StringUtils.isBlank(request.getTo()) || StringUtils.isBlank(request.getSubject())) {
            log.warn("Refusing to send an incomplete mail request (recipient and subject are required)");
            return MailSendResult.FAILED;
        }

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(request.getTo());
            helper.setSubject(request.getSubject());
            helper.setText(StringUtils.defaultString(request.getText()));
            String replyTo = StringUtils.isNotBlank(request.getReplyTo()) ? request.getReplyTo() : defaultReplyTo;
            if (StringUtils.isNotBlank(replyTo)) {
                helper.setReplyTo(replyTo);
            }
            mailSender.send(message);
            return MailSendResult.SENT;
        } catch (MessagingException e) {
            // Address parsing or body encoding: a malformed request, not a provider
            // problem.
            return classify(request, e);
        } catch (RuntimeException e) {
            // MailException family: the provider, the credentials or the socket.
            return classify(request, e);
        } catch (Exception e) {
            // Includes InterruptedException on an interrupted worker.
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return classify(request, e);
        }
    }

    /**
     * Turns a mail-stack failure into a reason a caller can act on. Causes are
     * walked because JavaMail wraps the real socket exception inside
     * MailSendException, and the provider's numeric reply only survives in the
     * message text.
     */
    private MailSendResult classify(MailMessageRequest request, Throwable failure) {
        MailSendResult result = MailSendResult.FAILED;
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 10; depth++) {
            MailSendResult candidate = classifyOne(current);
            if (candidate != null) {
                result = candidate;
                break;
            }
            current = current.getCause() == current ? null : current.getCause();
        }

        log.error("Mail send to [{}] failed as {}: {}", mask(request.getTo()), result, rootMessage(failure));
        return result;
    }

    private MailSendResult classifyOne(Throwable error) {
        if (error instanceof MailAuthenticationException) {
            return MailSendResult.AUTH_FAILED;
        }
        if (error instanceof UnknownHostException || error instanceof ConnectException
                || error instanceof NoRouteToHostException) {
            return MailSendResult.UNREACHABLE;
        }
        if (error instanceof SocketTimeoutException) {
            return MailSendResult.TIMEOUT;
        }

        String text = StringUtils.defaultString(error.getMessage()).toLowerCase();
        if (text.contains("read timed out") || text.contains("connect timed out") || text.contains("timeout")) {
            return MailSendResult.TIMEOUT;
        }
        if (text.contains("535") || text.contains("username and password not accepted")
                || text.contains("app password") || text.contains("authentication required")
                || text.contains("authenticationrequired")) {
            return MailSendResult.AUTH_FAILED;
        }
        if (text.contains("550") || text.contains("553") || text.contains("relay")
                || text.contains("not permitted") || text.contains("5.7.1")) {
            return MailSendResult.RELAY_DENIED;
        }
        if (text.contains("connection refused") || text.contains("unknownhost")
                || text.contains("no route to host") || text.contains("network is unreachable")
                || text.contains("could not connect to smtp host")) {
            return MailSendResult.UNREACHABLE;
        }
        return null;
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getClass().getSimpleName() + ": " + current.getMessage();
    }

    /**
     * Hides a mailbox address well enough for a response body, a shell history
     * entry or a log line: two leading characters plus the domain. Never use the
     * raw address in a log.
     */
    public static String mask(String address) {
        if (StringUtils.isBlank(address)) {
            return "";
        }
        String trimmed = address.trim();
        int at = trimmed.indexOf('@');
        String local = at >= 0 ? trimmed.substring(0, at) : trimmed;
        String domain = at >= 0 ? trimmed.substring(at + 1) : "";

        int visible = local.length() <= 2 ? 1 : 2;
        StringBuilder masked = new StringBuilder(local.substring(0, visible));
        masked.append("*".repeat(local.length() - visible));
        return domain.isEmpty() ? masked.toString() : masked.append('@').append(domain).toString();
    }
}
