package com.qrpublic.apartment.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.util.regex.Pattern;

/**
 * Public entry of a short link.
 *
 * <p>
 * The gateway owns the outside-to-inside mapping: {@code /s/{slug}} on the
 * public host is rewritten to {@code /publiclink/s/{slug}} before it reaches
 * this controller. From here the browser is sent to the SPA page route with the
 * same slug ({@code /p/{slug}}), and the page resolves the sale space by slug
 * through {@code POST /api/v1/publish/publink} - so the JWT never appears in
 * the address bar, the browser history or a Referer header.
 *
 * <p>
 * Every well-formed slug answers the same redirect whether or not it exists:
 * the page renders one generic "link unavailable" state after its own lookup,
 * which keeps this endpoint from telling a scanner which slugs are real.
 */
@Slf4j
@RestController
public class ShortLinkController {

    /**
     * Slugs are built from [a-z0-9-]; anything else is bounced to the bare page.
     */
    private static final Pattern SLUG_PATTERN = Pattern.compile("[A-Za-z0-9-]{1,160}");

    @GetMapping("/s/{slug}")
    public Mono<ResponseEntity<Void>> resolve(@PathVariable String slug) {
        final String target = SLUG_PATTERN.matcher(slug).matches() ? "/p/" + slug : "/p";
        log.debug("Short link [{}] resolves to [{}]", slug, target);
        return Mono.just(ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(target))
                .cacheControl(CacheControl.noStore())
                .build());
    }
}
