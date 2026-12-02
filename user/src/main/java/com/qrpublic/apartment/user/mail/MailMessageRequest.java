package com.qrpublic.apartment.user.mail;

import lombok.Builder;
import lombok.Value;

/**
 * One outgoing message, described only in transport terms.
 *
 * Deliberately no cc, bcc or attachments: nothing in this module needs them,
 * and
 * an unused field is exactly how {@code PictureDTO.link} ended up as dead
 * weight
 * carried through a whole flow.
 */
@Value
@Builder
public class MailMessageRequest {

    /** Recipient address. */
    String to;

    String subject;

    /** Plain-text body; this stack has no template engine, so no HTML. */
    String text;

    /**
     * Where replies should go. Nullable: a feature that does not care inherits
     * the module-wide {@code mail.reply-to}. It can never widen what the
     * provider accepts as From, because From is always the authenticated
     * account.
     */
    String replyTo;
}
