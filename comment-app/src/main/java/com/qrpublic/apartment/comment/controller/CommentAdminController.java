package com.qrpublic.apartment.comment.controller;

import com.qrpublic.apartment.comment.exception.ApplicationException;
import com.qrpublic.apartment.comment.request.ModerateDeleteCommentRequest;
import com.qrpublic.apartment.comment.response.CommentDTO;
import com.qrpublic.apartment.comment.service.CommentService;
import com.qrpublic.apartment.comment.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Map;

/**
 * Administrator moderation of comments.
 *
 * <p>
 * This replaces the identity-free internal delete as the way a comment is
 * removed by somebody who is not its author. The differences matter:
 * <ul>
 * <li>the caller is a real administrator, proven twice (gateway matcher and
 * {@link CommentAuthorisation} before the body is even decoded);</li>
 * <li>a reason is stored on the row and rendered in the comment's own place, so
 * the thread explains the gap instead of showing an unexplained
 * "[deleted]";</li>
 * <li>the actor, kind and time are recorded in an append-only event log;
 * and</li>
 * <li>the version the admin saw is echoed back, so a comment edited in the
 * meantime is not removed by a stale click.</li>
 * </ul>
 *
 * <p>
 * The route lives under {@code /comment/api/v1/admin/**}, which the gateway
 * restricts to the admin authorities. Every thread is covered: the requirement
 * is that an administrator may remove a comment anywhere, so product discussion
 * and news posts/guidelines share this one path.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/admin/comments")
public class CommentAdminController {

    private static final String USER_ID_HEADER = "X-User-ID";

    @Autowired
    CommentService commentService;

    @PostMapping("/{uuid}/delete")
    public Mono<ResponseEntity<CommentDTO>> delete(
            @PathVariable String uuid,
            @RequestBody(required = false) ModerateDeleteCommentRequest request,
            @RequestHeader(value = USER_ID_HEADER, required = false) String caller,
            @RequestHeader(value = CommentAuthorisation.ROLES_HEADER, required = false) String roles) {
        try {
            CommentAuthorisation.requireAdmin(roles);
        } catch (ApplicationException error) {
            return Mono.just(errorResponse(error));
        }
        return Mono.fromCallable(() -> commentService.moderateDelete(uuid, request, caller))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity)
                .onErrorResume(ApplicationException.class, error -> Mono.just(errorResponse(error)));
    }

    /**
     * Failure body the browser can act on. The shared convertor keeps the status
     * but not the reason, which would leave a stale-version refusal
     * indistinguishable from a permission one.
     */
    private static <T> ResponseEntity<T> errorResponse(ApplicationException error) {
        @SuppressWarnings("unchecked")
        ResponseEntity<T> response = (ResponseEntity<T>) ResponseEntity.status(error.getErrorCode())
                .body(Map.of("code", "MODERATION_REFUSED", "message", error.getErrorMessage()));
        return response;
    }
}
