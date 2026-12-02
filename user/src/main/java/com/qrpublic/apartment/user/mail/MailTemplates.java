package com.qrpublic.apartment.user.mail;

import org.springframework.stereotype.Component;

/**
 * The only place outgoing mail copy lives in this module.
 *
 * A new feature adds one method here and calls
 * {@code mailSenderService.send(MailTemplates.<something>)}; it never inlines a
 * subject or a body again, which keeps wording reviewable in a single file and
 * keeps {@link MailSenderService} free of feature knowledge.
 */
@Component
public class MailTemplates {

        static final String ADMIN_OTP_SUBJECT = "[PublicLink] Admin password change code";

        /**
         * The one-time code for the local admin password change.
         *
         * The ticket UUID is deliberately absent: the mailbox carries the code and
         * the terminal carries the ticket, so neither channel alone is enough to
         * rewrite a password.
         */
        public MailMessageRequest adminOtp(String userName, String otp, int ttlSeconds, String recipient,
                        String replyTo) {
                String text = """
                                An admin password change was requested on the PublicLink server.

                                Account: %s
                                Code:    %s

                                The code is valid for %d seconds and works once.

                                If you did not request this, ignore this email and check who can
                                reach the server - this endpoint only answers from the machine
                                itself.
                                """.formatted(userName, otp, ttlSeconds);

                return MailMessageRequest.builder()
                                .to(recipient)
                                .subject(ADMIN_OTP_SUBJECT)
                                .text(text)
                                .replyTo(replyTo)
                                .build();
        }
}
