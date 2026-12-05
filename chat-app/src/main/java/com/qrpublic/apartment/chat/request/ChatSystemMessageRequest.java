package com.qrpublic.apartment.chat.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Internal request from another service to append a system-generated message to
 * a signed-in player's chat.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChatSystemMessageRequest {

    private String ownerUsername;

    private String content;

    /**
     * Optional idempotency key from the producing service (for example the news
     * moderation request UUID). A retried delivery with the same key returns the
     * message created the first time instead of appending a duplicate.
     */
    private String sourceEventId;
}
