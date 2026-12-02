package com.qrpublic.apartment.adapter.user.response;

import lombok.Data;

/**
 * Outcome of /passChangeRequest. The recipient is masked, because this body can
 * end up in shell history or a terminal recording, while the mailbox address is
 * a personal one.
 */
@Data
public class SuperAdminPassChangeResponse {
    private String userName;
    /** OTP_SENT once the provider accepted the message. */
    private String status;
    private String message;
    /** Single-use id handed to /resetPassword; lives 60 seconds. */
    private String ticketReset;
    private int expiresInSeconds;
    private String recipient;
}
