package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.domain.ImageUploadPayload;
import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.request.CreatePostRequest;
import com.qrpublic.apartment.news.request.EditPostRequest;
import com.qrpublic.apartment.news.response.PostDTO;
import com.qrpublic.apartment.news.service.NewsService;
import com.qrpublic.apartment.news.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Authenticated write half of the news API: creating, editing and deleting a
 * post. These paths are NOT in the gateway permit-all list, and the gateway
 * additionally restricts them to the Admin/WRITER authorities, so reaching them
 * already required both a valid JWT and a role allowed to publish;
 * {@link NewsAuthorisation} re-checks that role as a second layer. The author
 * is
 * taken ONLY from the
 * gateway-forwarded X-User-ID header (inbound values of that header are
 * stripped
 * by the gateway, so it cannot be forged) — never from the body.
 *
 * Voting is deliberately absent: liking needs no account, so it lives with the
 * other public surface in {@link PublicNewsController}, under its own voter
 * key.
 *
 * Everything here is the plain-user surface: NEWS posts. Guidelines share the
 * edit/delete routes below (author-only rules cover the admin case) but are
 * created only through {@link NewsAdminController}.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/posts")
public class NewsWriteController {

        private static final String USER_ID_HEADER = "X-User-ID";

        @Autowired
        NewsService newsService;

        /** Hard ceiling while reading one multipart upload into memory. */
        @Value("${news.max-image-bytes:8388608}")
        private int maxUploadBytes;

        /**
         * Posts a NEWS entry with 0..4 images. Plain form fields arrive as parts,
         * files as FileParts; every file is capped during read, then the image
         * domain re-validates kind, magic bytes and size.
         *
         * <p>
         * The author needs the WRITER (or Admin) role. That is checked before a
         * single upload byte is read, so an account that may not publish cannot make
         * this service buffer eight megabytes per file just to be refused at the end.
         */
        @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        public Mono<ResponseEntity<PostDTO>> create(
                        @RequestPart("title") String title,
                        @RequestPart(value = "body", required = false) String body,
                        @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
                        @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles,
                        @RequestPart(value = "files", required = false) Flux<FilePart> files) {
                try {
                        NewsAuthorisation.requireAuthor(roles);
                } catch (ApplicationException error) {
                        return Mono.just(NewsImageHttp.error(error));
                }
                // flatMap keeps upload order (concurrency 1) and unwraps the read Mono.
                Flux<ImageUploadPayload> reads = files == null
                                ? Flux.empty()
                                : files.flatMap(file -> NewsImageHttp.readCapped(file, maxUploadBytes), 1);
                return reads
                                .collectList()
                                .flatMap(uploads -> Mono.fromCallable(() -> newsService.create(
                                                PostType.NEWS, buildRequest(title, body), uploads, caller))
                                                .subscribeOn(Schedulers.boundedElastic()))
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                                .onErrorResume(ApplicationException.class,
                                                error -> Mono.just(NewsImageHttp.error(error)));
        }

        /** Author-only title/body edit. */
        @PutMapping("/{uuid}")
        public Mono<ResponseEntity<PostDTO>> edit(
                        @PathVariable String uuid,
                        @RequestBody EditPostRequest request,
                        @RequestHeader(value = USER_ID_HEADER, required = false) String caller) {
                return Mono.fromCallable(() -> newsService.edit(uuid, request, caller))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        /**
         * Author-only soft delete; the thread and link stay explainable.
         */
        @DeleteMapping("/{uuid}")
        public Mono<ResponseEntity<Void>> delete(
                        @PathVariable String uuid,
                        @RequestHeader(value = USER_ID_HEADER, required = false) String caller) {
                return Mono.fromCallable(() -> newsService.delete(uuid, caller))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        private static CreatePostRequest buildRequest(String title, String body) {
                CreatePostRequest request = new CreatePostRequest();
                request.setTitle(blankToNull(title));
                request.setBody(body);
                return request;
        }

        private static String blankToNull(String value) {
                return value == null || value.isBlank() ? null : value;
        }
}
