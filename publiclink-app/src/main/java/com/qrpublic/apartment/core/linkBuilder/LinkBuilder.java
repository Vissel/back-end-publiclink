package com.qrpublic.apartment.core.linkBuilder;

import org.springframework.web.util.UriComponentsBuilder;

public class LinkBuilder {

    public static String buildPublicLink(String validToken) {
        return UriComponentsBuilder.fromPath("/publink")
                .queryParam("token", validToken)
                .build()
                .toUriString();
    }

    /**
     * Buyer-facing short link. The gateway maps {@code /s/{slug}} to the
     * resolver and the browser ends on the SPA page route {@code /p/{slug}},
     * so the JWT stays server-side. Kept host-relative on purpose: callers
     * prepend their own origin, exactly as they already do for
     * {@link #buildPublicLink(String)}.
     */
    public static String buildShortLink(String slug) {
        return UriComponentsBuilder.fromPath("/s").pathSegment(slug).build().toUriString();
    }

    public static String buildAuthenticationLink(String requestUuid, String validToken) {
        return UriComponentsBuilder.fromPath("/link")
                .queryParam("reqUuid", requestUuid)
                .queryParam("token", validToken)
                .build()
                .toUriString();
    }

    /**
     * Payment page URL handed to the seller. No authorization is required to
     * open it; the token carries the payment code claim.
     */
    public static String buildPaymentLink(String validToken) {
        return UriComponentsBuilder.fromPath("/payment")
                .queryParam("token", validToken)
                .build()
                .toUriString();
    }

    /**
     * Buyer password setup/reset page. The path is the frontend route; the
     * token is the single-use DB code, not a JWT.
     */
    public static String buildBuyerSetupPath(String tokenCode) {
        return UriComponentsBuilder.fromPath("/buyer-setup")
                .queryParam("token", tokenCode)
                .build()
                .toUriString();
    }

}
