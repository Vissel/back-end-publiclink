package com.qrpublic.apartment.news.response;

import lombok.Data;

import java.util.List;

/**
 * One post on the wire, feed card and detail alike (the feed simply ignores
 * the body's tail). Timestamps are ISO-8601 strings the frontend formats
 * dd/mm/yyyy hh:mm; commentCount was enriched from comment-app at read time.
 */
@Data
public class PostDTO {
    private String uuid;
    /** NEWS / GUIDELINE; decides the card's band and whether a vote bar shows. */
    private String type;
    private String title;
    private String body;
    private String authorUsername;
    /** Full name snapshot; shown on the card next to the avatar. */
    private String authorDisplayName;
    private int upCount;
    private int downCount;
    private int score;
    private int shareCount;
    private long commentCount;
    /** +1 / -1 of the viewer, null when anonymous or no vote yet. */
    private Integer myVote;
    private boolean deleted;
    /** ISO-8601 creation time, displayed next to the author. */
    private String createdAt;
    /** Non-null once the author edited the post (last-edit datetime on screen). */
    private String editedAt;
    /** Image-only subset of media, kept for older clients during the transition. */
    private List<PostImageDTO> images;
    /** Every active attachment in display order (images, videos, files). */
    private List<MediaDTO> media;

    /** Optimistic version the client MUST echo back on edit/delete/restore. */
    private long version;
    /** Moves only on a real content change; a no-op save leaves it. */
    private int contentRevision;
    /** Last account that actually changed the content. */
    private String lastEditedBy;

    /** Soft-deletion story; on a deleted post this is all a reader gets. */
    private String deletedAt;
    private String deletedBy;
    /** AUTHOR / ADMIN / SYSTEM */
    private String deletedActorKind;
    private String deletionReason;
    private String deletionReasonCode;
    private int deletionGeneration;
    /** deletedAt + 24h; the admin restore window; null while the post is live. */
    private String restoreUntil;
    /** createdAt + 12h; the poster's own delete window; null once it has passed. */
    private String posterDeleteDeadline;

    /** Server-computed capabilities for THIS caller. */
    private boolean canEdit;
    private boolean canDelete;
    private boolean canRequestModeration;
    private boolean canRestore;

    /** The post's one open moderation ask, when there is one. */
    private PendingRequestDTO pendingRequest;
}
