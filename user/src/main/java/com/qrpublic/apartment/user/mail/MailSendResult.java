package com.qrpublic.apartment.user.mail;

/**
 * What happened to a send, so a caller can branch instead of guessing.
 *
 * This is the contract the older senders in this codebase are missing:
 * {@code BackupOtpService.generateOtp()} hands back a session id even after
 * {@code JavaMailSender.send()} threw, which leaves its caller waiting for a
 * code nobody received. A mail feature here decides explicitly whether a given
 * result fails the request, degrades, or is worth retrying.
 */
public enum MailSendResult {

    /** The provider accepted the message. Delivery is still asynchronous. */
    SENT,

    /** No JavaMailSender bean, or no configured identity/credentials. */
    NOT_CONFIGURED,

    /** The server rejected the login: bad credentials or a missing app password. */
    AUTH_FAILED,

    /**
     * Host unknown or connection refused: DNS, firewall or outbound-port problem.
     */
    UNREACHABLE,

    /** Authenticated, but the provider refused to send for this sender address. */
    RELAY_DENIED,

    /** Connect/read/write timeout reached. */
    TIMEOUT,

    /** Anything else; the underlying message is in the log, never in a response. */
    FAILED
}
