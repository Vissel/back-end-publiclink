package com.qrpublic.apartment.news.core.model;

/**
 * What a news row is. NEWS is posted by any logged-in user and lives in the
 * sorted feed; GUIDELINE is admin-authored, pinned at the top of the feed and
 * carries no vote bar (rules are not ranked). The same strings are what
 * comment-app receives as its generic target_type (POST is used for NEWS
 * threads, GUIDELINE for guideline threads).
 */
public enum PostType {
    NEWS,
    GUIDELINE;

    public static PostType from(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
