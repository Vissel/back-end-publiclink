package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.domain.MediaDownload;
import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.request.VoteRequest;
import com.qrpublic.apartment.news.response.FeedResponse;
import com.qrpublic.apartment.news.response.NewsHealthResponse;
import com.qrpublic.apartment.news.response.PostDTO;
import com.qrpublic.apartment.news.response.PostPageResponse;
import com.qrpublic.apartment.news.response.ShareCountDTO;
import com.qrpublic.apartment.news.response.VoteResultDTO;
import com.qrpublic.apartment.news.service.NewsService;
import com.qrpublic.apartment.news.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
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
 * comment-app's split: anonymous visitors browse the feed, read a post with its
 * discussion, play its video and download its files.
 *
 * <p>
 * Two public writes live here deliberately, because the product rule is that
 * only authoring needs an account: counting a share, and voting. Everything
 * that
 * creates or changes a post stays in {@link NewsWriteController} (and, for
 * administrators, {@link NewsAdminController}) behind the JWT.
 *
 * <p>
 * Reads resolve their viewer through {@link NewsVoterIdentity}: a signed-in
 * visitor is keyed by the gateway-forwarded X-User-ID (stripped from inbound
 * browser requests, so it can never be forged here), an anonymous one by the
 * browser's own X-Device-Id. The optional role header is used ONLY to fill in
 * the capability flags (canEdit/canDelete/...) so the buttons the page renders
 * match what the server would actually allow; it never widens a read.
 *
 * <p>
 * A deleted post's detail is served as a tombstone: 200, with the deletion
 * reason and the restore deadline and nothing else. The direct link therefore
 * explains itself instead of 404-ing, while the content, author and media stay
 * private.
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

    /**
     * One feed page.
     *
     * <p>
     * With {@code page}/{@code size} this is the numbered shape the SPA uses
     * (1-based, exactly 20 rows, backend totals). With only {@code cursor} /
     * {@code limit} it keeps serving the previous bundle's keyset reads during
     * the release. Mixing the two modes is rejected instead of guessing.
     */
    @GetMapping("/posts")
    public Mono<ResponseEntity<?>> feed(
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles,
            @RequestHeader(value = NewsVoterIdentity.DEVICE_HEADER, required = false) String deviceId) {
        boolean numbered = page != null || size != null;
        boolean legacy = cursor != null || limit != null;
        if (numbered && legacy) {
            return Mono.just(ApiErrors.<Object>of("MIXED_PAGING",
                    "Use either page/size or cursor/limit, not both.", 400));
        }
        String voterKey = NewsVoterIdentity.resolve(caller, deviceId);
        boolean isAdmin = NewsAuthorisation.isAdmin(roles);
        boolean canAuthor = NewsAuthorisation.isAuthor(roles);
        if (numbered) {
            return Mono.fromCallable(() -> newsService.feedPage(sort, page, size, voterKey, isAdmin, canAuthor))
                    .subscribeOn(Schedulers.boundedElastic())
                    .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }
        return Mono.fromCallable(() -> newsService.feed(sort, cursor, limit, voterKey, isAdmin, canAuthor))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    /**
     * One post with its media, comment count, capabilities and the viewer's vote.
     */
    @GetMapping("/posts/{uuid}")
    public Mono<ResponseEntity<PostDTO>> detail(
            @PathVariable String uuid,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles,
            @RequestHeader(value = NewsVoterIdentity.DEVICE_HEADER, required = false) String deviceId) {
        return Mono.fromCallable(() -> newsService.detail(uuid,
                NewsVoterIdentity.resolve(caller, deviceId),
                NewsAuthorisation.isAdmin(roles),
                NewsAuthorisation.isAuthor(roles)))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    /**
     * One active attachment, streamed with range support. The unguessable uuid
     * is the capability; detached media and media of a deleted post are refused.
     */
    @GetMapping("/media/{uuid}")
    public Mono<ResponseEntity<Resource>> downloadMedia(@PathVariable String uuid) {
        return Mono.fromCallable(() -> newsService.downloadMedia(uuid))
                .subscribeOn(Schedulers.boundedElastic())
                .map(NewsImageHttp::mediaResponse)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    /**
     * Legacy alias of {@code /media/{uuid}}. Kept because URLs of already
     * delivered pages and share previews still point at it; the resolution is
     * the same table, so old image links keep working and honour removals.
     */
    @GetMapping("/image/{uuid}")
    public Mono<ResponseEntity<Resource>> downloadImageAlias(@PathVariable String uuid) {
        return downloadMedia(uuid);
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
     * device token.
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
