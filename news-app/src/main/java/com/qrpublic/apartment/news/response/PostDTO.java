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
    /** Non-null once the author edited the post ("(edited)" marker). */
    private String editedAt;
    private List<PostImageDTO> images;
}
