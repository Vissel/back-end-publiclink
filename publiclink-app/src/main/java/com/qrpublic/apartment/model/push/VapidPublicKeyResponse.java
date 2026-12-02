package com.qrpublic.apartment.model.push;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What the browser needs before it can subscribe.
 * <p>
 * {@code configured} is false when the server has no VAPID key pair, which is
 * the difference between "this browser cannot do push" and "this server is not
 * set up for it". The console shows a different message for each instead of a
 * switch that silently does nothing.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VapidPublicKeyResponse {

    /** The VAPID public key, base64url. Empty when not configured. */
    private String publicKey;

    private boolean configured;
}
