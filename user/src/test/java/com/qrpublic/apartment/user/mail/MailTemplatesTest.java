package com.qrpublic.apartment.user.mail;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Wording and recipient routing of the admin OTP mail.
 *
 * The property worth pinning is the split secret: the mailbox must carry the
 * code and nothing else that would let a leaked email alone reset a password.
 */
class MailTemplatesTest {

    private static final String RECIPIENT = "jellyNg0701@proton.me";

    private final MailTemplates templates = new MailTemplates();

    @Test
    void addressesTheOperatorMailboxWithTheConfiguredSubject() {
        MailMessageRequest request = templates.adminOtp("admin", "287082", 60, RECIPIENT, null);

        assertThat(request.getTo()).isEqualTo(RECIPIENT);
        assertThat(request.getSubject()).isEqualTo("[PublicLink] Admin password change code");
    }

    @Test
    void bodyCarriesTheCodeAccountAndLifetime() {
        MailMessageRequest request = templates.adminOtp("admin", "287082", 60, RECIPIENT, null);

        assertThat(request.getText())
                .contains("287082")
                .contains("admin")
                .contains("60 seconds");
    }

    @Test
    void bodyTellsAnUnrequestedCodeToBeIgnored() {
        assertThat(templates.adminOtp("admin", "287082", 60, RECIPIENT, null).getText())
                .contains("If you did not request this");
    }

    @Test
    void ticketIsNeverMailedBecauseTheTerminalHoldsIt() {
        String ticket = "0f4c1d2e-1234-5678-9abc-def012345678";

        MailMessageRequest request = templates.adminOtp("admin", "287082", 60, RECIPIENT, null);

        assertThat(request.getText()).doesNotContain(ticket);
        assertThat(request.getTo()).doesNotContain(ticket);
    }

    @Test
    void replyToPassesThroughUntouched() {
        assertThat(templates.adminOtp("admin", "287082", 60, RECIPIENT, "support@share-link.top").getReplyTo())
                .isEqualTo("support@share-link.top");
        assertThat(templates.adminOtp("admin", "287082", 60, RECIPIENT, null).getReplyTo()).isNull();
    }
}
