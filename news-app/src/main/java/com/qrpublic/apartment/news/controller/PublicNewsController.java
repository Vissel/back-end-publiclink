package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.response.FeedResponse;
import com.qrpublic.apartment.news.response.NewsHealthResponse;
import com.qrpublic.apartment.news.response.PostDTO;
import com.qrpublic.apartment.news.response.ShareCountDTO;
import com.qrpublic.apartment.news.service.NewsService;
import com.qrpublic.apartment.news.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Public (permit-all at the gateway) read half of the news API, mirroring
 * comment-app's split: anonymous visitors can browse the feed and read a
 * post with its discussion, while every write lives in
 * {@link NewsWriteController} behind the JWT.
 *
 * A logged-in visitor reaching these routes still gets the gateway-forwarded
 * X-User-ID, which decorates the pages with that viewer's own votes; the
 * header is stripped from inbound browser requests by the gateway, so it can
 * never be forged here.
 *
 * Blocking JPA work runs on boundedElastic; the reactive layer only carries it.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/public")
public class PublicNewsController {

    private static final String USER_ID_HEADER = "X-User-ID";

    @Autowired
    NewsService newsService;

    /** Public liveness probe used by the deployment health checks. */
    @GetMapping("/health")
    public Mono<ResponseEntity<NewsHealthResponse>> health() {
        return Mono.fromCallable(newsService::health)
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    /** One feed page: pinned guidelines (first page), sorted posts, cursor. */
    @GetMapping("/posts")
    public Mono<ResponseEntity<FeedResponse>> feed(
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller) {
        return Mono.fromCallable(() -> newsService.feed(sort, cursor, limit, caller))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    /** One post with its images, comment count and the viewer's vote. */
    @GetMapping("/posts/{uuid}")
    public Mono<ResponseEntity<PostDTO>> detail(
            @PathVariable String uuid,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller) {
        return Mono.fromCallable(() -> newsService.detail(uuid, caller))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    /** Image bytes; the unguessable uuid is the capability. */
    @GetMapping("/image/{uuid}")
    public Mono<ResponseEntity<byte[]>> downloadImage(@PathVariable String uuid) {
        return Mono.fromCallable(() -> newsService.downloadImage(uuid))
                .subscribeOn(Schedulers.boundedElastic())
                .map(NewsImageHttp::imageResponse)
                .onErrorResume(ApplicationException.class, error -> Mono.just(NewsImageHttp.error(error)));
    }

    /**
     * Counts one share click AFTER the client copied the link. Public like
     * the feed itself: the copy works for anonymous readers too.
     */
    @PostMapping("/posts/{uuid}/share")
    public Mono<ResponseEntity<ShareCountDTO>> share(@PathVariable String uuid) {
        return Mono.fromCallable(() -> newsService.share(uuid))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }
}
