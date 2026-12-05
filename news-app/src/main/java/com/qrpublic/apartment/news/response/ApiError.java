package com.qrpublic.apartment.news.response;

import lombok.Data;

/**
 * Human-readable failure body.
 *
 * <p>
 * The existing {@code ResponseEntityConvertor} keeps the HTTP status but drops
 * the reason, which left the browser showing a bare "403" and no idea which
 * rule it hit. Every write path that can be refused for an operational reason
 * (stale version, expired window, pending request, deleted target, bad upload)
 * answers with this body instead, and the frontend shows {@code message}
 * verbatim (it is already localised for the default cases through
 * {@code code}).
 */
@Data
public class ApiError {
    /** Stable machine code, e.g. STALE_VERSION, DELETE_WINDOW_CLOSED. */
    private String code;
    /** Server-side English detail for logs and for custom text. */
    private String message;

    public ApiError() {
    }

    public ApiError(String code, String message) {
        this.code = code;
        this.message = message;
    }
}
