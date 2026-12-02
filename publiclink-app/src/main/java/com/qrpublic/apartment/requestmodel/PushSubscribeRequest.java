package com.qrpublic.apartment.requestmodel;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A browser push subscription exactly as {@code PushSubscription.toJSON()}
 * reports it: the endpoint the push service will POST to, plus the two client
 * keys needed to encrypt a payload for that browser alone.
 * <p>
 * Carries no username. Whose subscription this is comes from the
 * gateway-forwarded identity header, never from the body, so a browser cannot
 * subscribe somebody else's account.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PushSubscribeRequest {

    private String endpoint;

    private Keys keys;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Keys {
        /** Client ECDH public key, base64url. */
        private String p256dh;
        /** Client auth secret, base64url. */
        private String auth;
    }
}
