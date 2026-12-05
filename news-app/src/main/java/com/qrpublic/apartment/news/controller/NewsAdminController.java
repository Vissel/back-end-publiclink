package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.core.model.ActorKind;
import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.domain.MediaUploadPayload;
import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.request.CreatePostRequest;
import com.qrpublic.apartment.news.request.DeletePostRequest;
import com.qrpublic.apartment.news.request.EditPostRequest;
import com.qrpublic.apartment.news.request.ModerationRequestCreate;
import com.qrpublic.apartment.news.request.RestorePostRequest;
import com.qrpublic.apartment.news.response.ModerationRequestDTO;
import com.qrpublic.apartment.news.response.PageOf;
import com.qrpublic.apartment.news.response.PostDTO;
import com.qrpublic.apartment.news.response.PostEventDTO;
import com.qrpublic.apartment.news.response.PostPageResponse;
import com.qrpublic.apartment.news.service.NewsService;
import com.qrpublic.apartment.news.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Arrays;
import java.util.List;

/**
 * Administrator surface: guidelines, acting on anybody's post, moderation asks,
 * restoring a deletion, and the management log.
 *
 * <p>
 * Every method here calls {@link NewsAuthorisation#requireAdmin} BEFORE reading
 * a body or an upload. The gateway already restricts
 * {@code /news/api/v1/admin/**} to the admin authorities, but this module runs
 * with its own guard for the same reason {@code NewsWriteController} does: a
 * request that reached this port directly, or a gateway deployed behind an
 * older
 * jar, must still be refused.
 *
 * <p>
 * Acting as an administrator here means two concrete consequences, both
 * intentional: there is no 12 hour window (an admin may delete at any age), and
 * deleting somebody else's post terminates a pending ask rather than
 * "fulfilling"
 * it. The domain records which of the two happened.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/admin")
public class NewsAdminController {

    private static final String USER_ID_HEADER = "X-User-ID";

    @Autowired
    NewsService newsService;

    @Value("${news.max-video-bytes:52428800}")
    private long maxUploadBytes;

    // ------------------------------------------------------------- guidelines

    /** Posts a GUIDELINE entry with 0..N attachments (admin only). */
    @PostMapping(path = "/posts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ResponseEntity<PostDTO>> createGuideline(
            @RequestPart("title") String title,
            @RequestPart(value = "body", required = false) String body,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles,
            @RequestPart(value = "files", required = false) Flux<FilePart> files) {
        try {
            // Admin only: a guideline is a pinned rule, not a post.
            NewsAuthorisation.requireAdmin(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        Flux<MediaUploadPayload> reads = files == null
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
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    // -------------------------------------------------------------- post CRUD

    /** Admin edit of any post, including a poster's own (JSON, media preserved). */
    @PutMapping(path = "/posts/{uuid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Mono<ResponseEntity<PostDTO>> editJson(
            @PathVariable String uuid,
            @RequestBody EditPostRequest request,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles) {
        return editInternal(uuid, request, List.of(), caller, roles);
    }

    /** Admin edit with media changes (add/remove/reorder). */
    @PutMapping(path = "/posts/{uuid}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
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
        return reads.collectList()
                .flatMap(uploads -> editInternal(uuid, request, uploads, caller, roles));
    }

    /** Admin soft delete with a reason, at any age. */
    @DeleteMapping("/posts/{uuid}")
    public Mono<ResponseEntity<PostDTO>> delete(
            @PathVariable String uuid,
            @RequestBody DeletePostRequest request,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles) {
        try {
            NewsAuthorisation.requireAdmin(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        return Mono.fromCallable(() -> newsService.delete(uuid, request, caller, ActorKind.ADMIN))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    /** Undo a deletion inside the 24 hour window. */
    @PostMapping("/posts/{uuid}/restore")
    public Mono<ResponseEntity<PostDTO>> restore(
            @PathVariable String uuid,
            @RequestBody RestorePostRequest request,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles) {
        try {
            NewsAuthorisation.requireAdmin(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        return Mono.fromCallable(() -> newsService.restore(uuid, request, caller))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    // -------------------------------------------------------------- moderation

    /** Ask the poster to edit or delete before an explicit deadline. */
    @PostMapping("/posts/{uuid}/moderation-requests")
    public Mono<ResponseEntity<ModerationRequestDTO>> requestModeration(
            @PathVariable String uuid,
            @RequestBody ModerationRequestCreate request,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles) {
        try {
            NewsAuthorisation.requireAdmin(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        return Mono.fromCallable(() -> newsService.requestModeration(uuid, request, caller))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    /** Every ask raised against one post, newest first. */
    @GetMapping("/posts/{uuid}/requests")
    public Mono<ResponseEntity<List<ModerationRequestDTO>>> requestsOfPost(
            @PathVariable String uuid,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles) {
        try {
            NewsAuthorisation.requireAdmin(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        return Mono.fromCallable(() -> newsService.requestsOfPost(uuid))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    /** The request log, with optional status/action filters. */
    @GetMapping("/moderation-requests")
    public Mono<ResponseEntity<PageOf<ModerationRequestDTO>>> moderationRequests(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles) {
        try {
            NewsAuthorisation.requireAdmin(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        return Mono.fromCallable(() -> newsService.adminRequests(status, action, page, size))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    // ------------------------------------------------------------- management

    /** Posts, live or deleted, for the management page and the restore action. */
    @GetMapping("/posts")
    public Mono<ResponseEntity<PostPageResponse>> posts(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String author,
            @RequestParam(required = false) String deleted,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles) {
        try {
            NewsAuthorisation.requireAdmin(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        return Mono.fromCallable(() -> newsService.adminPosts(type, author, deleted, page, size))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    /** The append-only audit trail of one post. */
    @GetMapping("/posts/{uuid}/events")
    public Mono<ResponseEntity<PageOf<PostEventDTO>>> events(
            @PathVariable String uuid,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestHeader(value = NewsAuthorisation.ROLES_HEADER, required = false) String roles) {
        try {
            NewsAuthorisation.requireAdmin(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        return Mono.fromCallable(() -> newsService.events(uuid, page, size))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
    }

    // ---------------------------------------------------------------- helpers

    private Mono<ResponseEntity<PostDTO>> editInternal(String uuid, EditPostRequest request,
            List<MediaUploadPayload> uploads, String caller, String roles) {
        try {
            NewsAuthorisation.requireAdmin(roles);
        } catch (ApplicationException error) {
            return Mono.just(ApiErrors.of(error));
        }
        return Mono.fromCallable(() -> newsService.edit(uuid, request, uploads, caller, ActorKind.ADMIN))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(ApiErrors.of(error)));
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
