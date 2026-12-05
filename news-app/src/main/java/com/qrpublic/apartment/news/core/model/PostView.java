package com.qrpublic.apartment.news.core.model;

import lombok.Data;

import java.sql.Timestamp;
import java.util.List;

/**
 * Internal view of one post, entity-free and ready for the response DTO.
 *
 * <p>
 * commentCount is enriched best effort from comment-app; myVote is null for
 * anonymous viewers. The internal row id never reaches the wire.
 *
 * <p>
 * A DELETED post is reduced to a tombstone before it leaves this class: title,
 * body, author, media, votes and comment counts are dropped, leaving only the
 * uuid, the type, the deletion story and the restore deadline. That is what the
 * direct link renders, and it is why deleting no longer has to erase the body:
 * the reason replaces the content instead.
 */
@Data
public class PostView {
    /** Internal row id (vote/comment enrichment only; never exposed). */
    private Long id;
    private String uuid;
    /** NEWS / GUIDELINE */
    private String type;
    private String title;
    private String body;
    private String authorUsername;
    private String authorDisplayName;
    private int upCount;
    private int downCount;
    private int score;
    private int shareCount;
    /** Live comments in comment-app for this post; 0 when unreachable. */
    private long commentCount;
    /** +1 / -1 of the viewer, null when anonymous or no vote yet. */
    private Integer myVote;
    private boolean deleted;
    private Timestamp createdAt;
    private Timestamp editedAt;

    /** Optimistic version the client must echo back on the next mutation. */
    private long version;
    /** Moves only on a real content change; a no-op save leaves it. */
    private int contentRevision;
    private String lastEditedBy;

    private Timestamp deletedAt;
    private String deletedBy;
    /** AUTHOR / ADMIN / SYSTEM */
    private String deletedActorKind;
    private String deletionReason;
    private String deletionReasonCode;
    private int deletionGeneration;
    /** deletedAt + 24h; null while the post is live. */
    private Timestamp restoreUntil;
    /** deletedAt + 12h; null for admins and after the window. */
    private Timestamp posterDeleteDeadline;

    private List<MediaView> media;
    private List<ImageView> images;

    /** What THIS caller may do right now; computed server-side, never guessed. */
    private boolean canEdit;
    private boolean canDelete;
    private boolean canRequestModeration;
    private boolean canRestore;

    /** The post's one open moderation ask, when there is one. */
    private PendingRequestView pendingRequest;

    /**
     * Drops everything a reader must not see once the post is deleted. The
     * tombstone keeps the deletion story and the restore deadline only.
     */
    public void reduceToTombstone() {
        this.title = null;
        this.body = null;
        this.authorUsername = null;
        this.authorDisplayName = null;
        this.upCount = 0;
        this.downCount = 0;
        this.score = 0;
        this.shareCount = 0;
        this.commentCount = 0;
        this.myVote = null;
        this.editedAt = null;
        this.media = List.of();
        this.images = List.of();
        this.canEdit = false;
        this.canDelete = false;
        this.canRequestModeration = false;
    }
}
