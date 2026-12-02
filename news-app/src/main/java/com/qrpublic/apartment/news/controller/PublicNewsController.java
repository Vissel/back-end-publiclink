package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.request.VoteRequest;
import com.qrpublic.apartment.news.response.FeedResponse;
import com.qrpublic.apartment.news.response.NewsHealthResponse;
import com.qrpublic.apartment.news.response.PostDTO;
import com.qrpublic.apartment.news.response.ShareCountDTO;
import com.qrpublic.apartment.news.response.VoteResultDTO;
import com.qrpublic.apartment.news.service.NewsService;
import com.qrpublic.apartment.news.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Public (permit-all at the gateway) half of the news API, mirroring
 * comment-app's
 * split: anonymous visitors browse the feed and read a post with its
 * discussion.
 *
 * <p>
 * Two public writes live here deliberately, because the product rule is that
 * only
 * authoring needs an account: counting a share, and voting. Everything that
 * creates or changes a post stays in {@link NewsWriteController} behind the
 * JWT.
 *
 * <p>
 * Reads and votes resolve their viewer through {@link NewsVoterIdentity}: a
 * signed-in visitor is keyed by the gateway-forwarded X-User-ID (stripped from
 * inbound browser requests, so it can never be forged here), an anonymous one
 * by
 * the browser's own X-Device-Id. The logged-in case is what decorates pages
 * with
 * that viewer's own votes; the device case makes the same decoration work for a
 * visitor who never signed in.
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
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsVoterIdentity.DEVICE_HEADER, required = false) String deviceId) {
        return Mono.fromCallable(() -> newsService.feed(sort, cursor, limit,
                NewsVoterIdentity.resolve(caller, deviceId)))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    /** One post with its images, comment count and the viewer's vote. */
    @GetMapping("/posts/{uuid}")
    public Mono<ResponseEntity<PostDTO>> detail(
            @PathVariable String uuid,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsVoterIdentity.DEVICE_HEADER, required = false) String deviceId) {
        return Mono.fromCallable(() -> newsService.detail(uuid,
                NewsVoterIdentity.resolve(caller, deviceId)))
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
     * Counts one share click AFTER the client copied the link. Open to anonymous
     * readers, because copying the link works for them too.
     */
    @PostMapping("/posts/{uuid}/share")
    public Mono<ResponseEntity<ShareCountDTO>> share(@PathVariable String uuid) {
        return Mono.fromCallable(() -> newsService.share(uuid))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    /**
     * One vote click: 1 up, -1 down, 0 clear. Public on purpose — liking does not
     * need an account — but still one vote per viewer, keyed by
     * {@link NewsVoterIdentity}: the account when signed in, else this browser's
     * device token. The toggle/clear rules therefore work identically for both.
     * <p>
     * A visitor with neither (a bare curl, or a client that refused storage) has
     * no dedupe key and is refused, rather than being allowed an unlimited tally.
     */
    @PostMapping("/posts/{uuid}/vote")
    public Mono<ResponseEntity<VoteResultDTO>> vote(
            @PathVariable String uuid,
            @RequestBody VoteRequest request,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsVoterIdentity.DEVICE_HEADER, required = false) String deviceId) {
        return Mono.fromCallable(() -> newsService.vote(uuid,
                request == null ? null : request.getVote(),
                NewsVoterIdentity.resolve(caller, deviceId)))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }
}
