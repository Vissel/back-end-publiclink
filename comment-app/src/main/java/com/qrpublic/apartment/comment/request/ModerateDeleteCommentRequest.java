package com.qrpublic.apartment.comment.request;

import lombok.Data;

/**
 * An administrator removing one comment.
 *
 * <p>
 * {@code reason} is what the comment's own place will show instead of its text.
 * Blank means the default "this comment was deleted because it was
 * inappropriate" — an empty box must not produce an empty explanation.
 *
 * <p>
 * {@code expectedVersion} is the version the admin saw in the row; a mismatch
 * means somebody edited it in the meantime and the action is refused rather
 * than
 * silently applied to different content.
 */
@Data
public class ModerateDeleteCommentRequest {
    private String reason;
    /** INAPPROPRIATE / CUSTOM */
    private String reasonCode;
    private Long expectedVersion;
}
