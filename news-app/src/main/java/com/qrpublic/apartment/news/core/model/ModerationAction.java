package com.qrpublic.apartment.news.core.model;

/**
 * What an administrator asks the poster to do before the deadline.
 *
 * <p>
 * An EDIT is satisfied by a real content change made by the poster. A DELETE
 * is satisfied only by a deletion the poster is still allowed to make (within
 * the 12 hour window); after that window an admin or the deadline worker must
 * do it, because the poster no longer has that right.
 */
public enum ModerationAction {
    EDIT,
    DELETE;

    public static ModerationAction from(String raw) {
        if (raw == null) {
            return null;
        }
        for (ModerationAction action : values()) {
            if (action.name().equalsIgnoreCase(raw.trim())) {
                return action;
            }
        }
        return null;
    }
}
