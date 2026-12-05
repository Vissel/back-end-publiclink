package com.qrpublic.apartment.news.core.model;

/**
 * What one attachment of a post is.
 *
 * <p>
 * The kind decides how the browser is allowed to consume it: IMAGE renders
 * inline in the collage, VIDEO renders in a player over a range-capable
 * stream, FILE is always a download (never displayed inline, never sniffed as
 * something else). The kind is derived from the verified container, not from
 * what the uploader typed in the file name.
 */
public enum MediaKind {
    IMAGE,
    VIDEO,
    FILE
}
