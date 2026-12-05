package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.response.ModerationRequestDTO;
import com.qrpublic.apartment.news.response.PageOf;
import com.qrpublic.apartment.news.service.NewsService;
import com.qrpublic.apartment.news.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * The signed-in visitor's own surface. Right now it holds exactly one thing:
 * the
 * moderation asks standing against their posts, which is what the news page
 * pops up on arrival.
 *
 * <p>
 * The caller is the gateway-forwarded X-User-ID and the query is scoped to that
 * account on the server. The endpoint deliberately keeps working for an account
 * whose WRITER role was removed: the ask still exists, it still has a deadline,
 * and the poster still needs to see it even if they can no longer act on it
 * (the
 * capabilities in the row tell the popup which buttons to offer).
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/me")
public class NewsMeController {

    private static final String USER_ID_HEADER = "X-User-ID";

    @Autowired
    NewsService newsService;

    @GetMapping("/moderation-requests")
    public Mono<ResponseEntity<PageOf<ModerationRequestDTO>>> pendingRequests(
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        if (caller == null || caller.isBlank()) {
            return Mono.just(ApiErrors.of("UNAUTHENTICATED", "Authentication is required.", 401));
        }
        return Mono.fromCallable(() -> newsService.pendingForAuthor(caller, page, size))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }
}
