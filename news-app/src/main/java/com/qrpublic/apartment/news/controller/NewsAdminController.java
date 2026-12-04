package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.domain.ImageUploadPayload;
import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.request.CreatePostRequest;
import com.qrpublic.apartment.news.response.PostDTO;
import com.qrpublic.apartment.news.service.NewsService;
import com.qrpublic.apartment.news.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Admin-only creation surface. The gateway restricts /news/api/v1/admin/**
 * to the admin authorities (its established role gate — downstream services
 * run with method security disabled), so reaching this route already proved
 * an Admin/Badminton_Admin token; the author is still taken ONLY from the
 * forwarded X-User-ID.
 *
 * Guidelines are created here and nowhere else; editing and deleting them
 * goes through the author-only routes in {@link NewsWriteController}, whose
 * author check covers the admin case without a second code path.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/admin")
public class NewsAdminController {

    private static final String USER_ID_HEADER = "X-User-ID";

    @Autowired
    NewsService newsService;

    /** Hard ceiling while reading one multipart upload into memory. */
    @Value("${news.max-image-bytes:8388608}")
    private int maxUploadBytes;

    /** Posts a GUIDELINE entry with 0..4 images; same plumbing as a NEWS post. */
    @PostMapping(path = "/posts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ResponseEntity<PostDTO>> createGuideline(
            @RequestPart("title") String title,
            @RequestPart(value = "body", required = false) String body,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles,
            @RequestPart(value = "files", required = false) Flux<FilePart> files) {
        try {
            // The route is already admin-restricted at the gateway; this is the
            // same second layer the plain authoring route carries, checked before
            // any upload byte is read.
            NewsAuthorisation.requireAuthor(roles);
        } catch (ApplicationException error) {
            return Mono.just(NewsImageHttp.error(error));
        }
        Flux<ImageUploadPayload> reads = files == null
                ? Flux.empty()
                : files.flatMap(file -> NewsImageHttp.readCapped(file, maxUploadBytes), 1);
        return reads
                .collectList()
                .flatMap(uploads -> Mono.fromCallable(() -> {
                    CreatePostRequest request = new CreatePostRequest();
                    request.setTitle(title == null || title.isBlank() ? null : title.trim());
                    request.setBody(body);
                    return newsService.create(PostType.GUIDELINE, request, uploads, caller);
                }).subscribeOn(Schedulers.boundedElastic()))
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(NewsImageHttp.error(error)));
    }
}
