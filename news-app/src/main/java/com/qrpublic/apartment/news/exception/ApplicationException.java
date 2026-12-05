package com.qrpublic.apartment.news.exception;

/**
 * Base exception of the news module; {@code errorCode} doubles as the HTTP
 * status the service template puts on the response (comment-app's
 * arrangement).
 *
 * <p>
 * {@code code} is the machine-readable reason the browser can act on
 * ({@code STALE_VERSION}, {@code DELETE_WINDOW_CLOSED},
 * {@code PENDING_REQUEST},
 * {@code RESTORE_WINDOW_CLOSED}, {@code POST_DELETED}, ...). It travels in the
 * {@code ApiError} body; without it the frontend could only show a bare status
 * number, which is exactly what made the old delete flow unexplainable.
 */
public class ApplicationException extends RuntimeException {
    private final int errorCode;
    private final String errorMessage;
    private final String code;

    public ApplicationException(String message, int errorCode) {
        this(message, (String) null, errorCode);
    }

    public ApplicationException(String message, String code, int errorCode) {
        super(message);
        this.errorCode = errorCode;
        this.errorMessage = message;
        this.code = code;
    }

    public ApplicationException(String message, Throwable cause, int errorCode) {
        super(message, cause);
        this.errorCode = errorCode;
        this.errorMessage = message;
        this.code = null;
    }

    public int getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public String getCode() {
        return code;
    }
}
