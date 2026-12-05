package com.qrpublic.apartment.news.core.model;

/**
 * Lifecycle of one moderation request.
 *
 * <p>
 * Only {@link #PENDING} holds the post's unique pending slot. The terminal
 * states keep the honest story: a delete performed to end an EDIT ask is
 * {@link #TERMINATED_BY_DELETE}, never a "fulfilled edit", and a deadline hit
 * is {@link #AUTO_DELETED} with the SYSTEM actor.
 */
public enum ModerationStatus {
    PENDING,
    FULFILLED_EDIT,
    FULFILLED_DELETE,
    TERMINATED_BY_DELETE,
    AUTO_DELETED
}
