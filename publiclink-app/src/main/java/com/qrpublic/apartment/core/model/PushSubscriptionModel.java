package com.qrpublic.apartment.core.model;

import lombok.Builder;
import lombok.Data;

import java.sql.Timestamp;

/**
 * Core layer view of a browser push subscription. The endpoint is the external
 * identifier: it is what the browser sends when it unsubscribes.
 */
@Data
@Builder
public class PushSubscriptionModel {
    private Long id;
    private String username;
    private String endpoint;
    /** Client ECDH public key, base64url. */
    private String p256dh;
    /** Client auth secret, base64url. */
    private String auth;
    private Timestamp lastSeenAt;
}
