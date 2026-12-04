package com.qrpublic.apartment.comment.exception;

/**
 * Attachment-limit failure of the comment upload path. Unlike a plain
 * {@link ApplicationException} it carries a stable machine-readable code, so
 * the controller can answer with a JSON body ({@code {code, message, limits}})
 * the composer can localise instead of an empty 4xx.
 */
public class CommentAttachmentException extends ApplicationException {

    private final String code;

    public CommentAttachmentException(String code, String message, int httpStatus) {
        super(message, httpStatus);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
