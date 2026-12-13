package com.qrpublic.apartment.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The resolver is the gateway's inside half: it must answer one uniform 302,
 * leaking nothing about which slugs exist.
 */
class ShortLinkControllerTest {

    private final ShortLinkController controller = new ShortLinkController();

    @Test
    void redirectsAWellFormedSlugToThePageRoute() {
        ResponseEntity<Void> response = controller.resolve("nguyen-van-an-yoga-ab12cd34").block();

        assertThat(response).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).hasToString("/p/nguyen-van-an-yoga-ab12cd34");
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
    }

    @Test
    void bouncesAMalformedSlugToTheBarePage() {
        ResponseEntity<Void> response = controller.resolve("bad slug!").block();

        assertThat(response).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).hasToString("/p");
    }
}
