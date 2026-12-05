package com.qrpublic.apartment.news.response;

import lombok.Data;

/**
 * The moderation ask standing against a post, as the news page and the poster's
 * popup need it: what was asked, why, by whom and by when.
 */
@Data
public class PendingRequestDTO {
    private String uuid;
    /** EDIT / DELETE */
    private String action;
    private String reason;
    private String requestedBy;
    /** ISO-8601 deadline; the popup counts down to it. */
    private String deadlineAt;
}
