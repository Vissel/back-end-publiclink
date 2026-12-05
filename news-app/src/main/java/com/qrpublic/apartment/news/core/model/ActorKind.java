package com.qrpublic.apartment.news.core.model;

/**
 * Who performed an action on a post or a request.
 *
 * <p>
 * The distinction is load-bearing, not cosmetic: an EDIT request is fulfilled
 * only by {@link #AUTHOR}, an admin delete terminates a request instead of
 * fulfilling it, and a deadline hit is always {@link #SYSTEM}. Collapsing these
 * into "the actor's username" would make an admin cleanup look like the poster
 * complying.
 */
public enum ActorKind {
    AUTHOR,
    ADMIN,
    SYSTEM
}
