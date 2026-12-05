package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.core.model.ActorKind;
import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.domain.MediaUploadPayload;
import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.request.CreatePostRequest;
import com.qrpublic.apartment.news.request.DeletePostRequest;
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

import java.util.Arrays;
import java.util.List;

/**
 * Authenticated write half of the news API: creating, editing and deleting a
 * post.
 *
 * <p>
 * These paths are NOT in the gateway permit-all list, and the gateway
 * additionally restricts them to the Admin/Badminton_Admin/WRITER authorities,
 * so reaching them already required both a valid JWT and a role allowed to
 * publish. {@link NewsAuthorisation} re-checks that role BEFORE a single upload
 * byte is read, which is the second layer the plan requires: an account that
 * may not publish cannot make this service buffer fifty megabytes just to be
 * refused at the end.
 *
 * <p>
 * The author is taken ONLY from the gateway-forwarded X-User-ID header (inbound
 * values are stripped by the gateway, so it cannot be forged) — never from the
 * body.
 *
 * <p>
 * An administrator using these routes acts as ADMIN (no 12 hour window, may
 * touch anybody's post); everyone else acts as AUTHOR and the domain enforces
 * ownership. An admin who happens to own the post is treated as the poster for
 * the purpose of satisfying their own moderation ask — that decision lives in
 * the domain, which is the only layer that knows the row's author.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/posts")
public class NewsWriteController {

    private static final String USER_ID_HEADER = "X-User-ID";

    @Autowired
    NewsService newsService;

    /**
     * Hard ceiling while reading one multipart upload into memory. This is the
     * largest single attachment the product allows (a video); the media domain
     * then applies the tighter per-kind limit.
     */
    @Value("${news.max-video-bytes:52428800}")
    private long maxUploadBytes;

    /** Posts a NEWS entry with 0..N attachments. */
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
            return Mono.just(ApiErrors.of(error));
        }
        Flux<MediaUploadPayload> reads = files == null
                ? Flux.empty()
                : files.flatMap(file -> NewsImageHttp.readCapped(file, maxUploadBytes), 1);
        return reads
                .collectList()
                .flatMap(uploads -> Mono.fromCallable(() -> newsService.create(
                        PostType.NEWS, buildCreateRequest(title, body), uploads, caller))
                        .subscribeOn(Schedulers.boundedElastic()))
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    /** JSON title/body edit (no new files); existing media is preserved. */
    @PutMapping(path = "/{uuid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Mono<ResponseEntity<PostDTO>> editJson(
            @PathVariable String uuid,
            @RequestBody EditPostRequest request,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles) {
        return editInternal(uuid, request, List.of(), caller, roles);
    }

    /**
     * Multipart edit: title/body, the desired order of retained attachments and
     * any new uploads. An empty {@code retainedMediaUuids} part removes every
     * existing attachment; omitting the part keeps them.
     */
    @PutMapping(path = "/{uuid}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ResponseEntity<PostDTO>> editMultipart(
            @PathVariable String uuid,
            @RequestPart("title") String title,
            @RequestPart(value = "body", required = false) String body,
            @RequestPart(value = "expectedVersion", required = false) String expectedVersion,
            @RequestPart(value = "retainedMediaUuids", required = false) String retainedCsv,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles,
            @RequestPart(value = "files", required = false) Flux<FilePart> files) {
        EditPostRequest request = new EditPostRequest();
        request.setTitle(title);
        request.setBody(body);
        request.setExpectedVersion(parseVersion(expectedVersion));
        request.setRetainedMediaUuids(parseUuids(retainedCsv));
        Flux<MediaUploadPayload> reads = files == null
                ? Flux.empty()
                : files.flatMap(file -> NewsImageHttp.readCapped(file, maxUploadBytes), 1);
        return reads
                .collectList()
                .flatMap(uploads -> editInternal(uuid, request, uploads, caller, roles));
    }

    /**
     * Soft delete with a reason; the poster's 12 hour window is enforced
     * server-side.
     */
    @DeleteMapping("/{uuid}")
    public Mono<ResponseEntity<PostDTO>> delete(
            @PathVariable String uuid,
            @RequestBody DeletePostRequest request,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles) {
        try {
            NewsAuthorisation.requireAuthor(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        ActorKind kind = NewsAuthorisation.isAdmin(roles) ? ActorKind.ADMIN : ActorKind.AUTHOR;
        return Mono.fromCallable(() -> newsService.delete(uuid, request, caller, kind))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    private Mono<ResponseEntity<PostDTO>> editInternal(String uuid, EditPostRequest request,
            List<MediaUploadPayload> uploads, String caller, String roles) {
        try {
            NewsAuthorisation.requireAuthor(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        ActorKind kind = NewsAuthorisation.isAdmin(roles) ? ActorKind.ADMIN : ActorKind.AUTHOR;
        return Mono.fromCallable(() -> newsService.edit(uuid, request, uploads, caller, kind))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    private static CreatePostRequest buildCreateRequest(String title, String body) {
        CreatePostRequest request = new CreatePostRequest();
        request.setTitle(blankToNull(title));
        request.setBody(body);
        return request;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static Long parseVersion(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("expectedVersion must be a number.");
        }
    }

    /** Comma-separated uuids; an explicitly empty part means "remove all". */
    private static List<String> parseUuids(String csv) {
        if (csv == null) {
            return null;
        }
        String trimmed = csv.trim();
        if (trimmed.isEmpty()) {
            return List.of();
        }
        return Arrays.stream(trimmed.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .toList();
    }
}
