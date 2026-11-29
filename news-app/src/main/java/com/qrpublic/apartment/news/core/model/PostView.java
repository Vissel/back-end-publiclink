package com.qrpublic.apartment.news.core.model;

import lombok.Data;

import java.sql.Timestamp;
import java.util.List;

/**
 * Internal view of one post, entity-free and ready for the response DTO.
 * commentCount is enriched best effort from comment-app; myVote is null for
 * anonymous viewers. The internal row id never reaches the wire.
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
    private List<ImageView> images;
}
