package com.qrpublic.apartment.news.response;

import lombok.Data;

/**
 * One append-only audit row of a post on the management page.
 *
 * <p>
 * {@code actorKind} is what keeps the story honest: the same post can be
 * edited by its author, deleted by an admin and swept by the system within a
 * minute, and the log has to say which was which.
 */
@Data
public class PostEventDTO {
    private String uuid;
    private String eventType;
    private String actorUsername;
    /** AUTHOR / ADMIN / SYSTEM */
    private String actorKind;
    private String detail;
    private String occurredAt;
}
