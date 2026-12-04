package com.qrpublic.apartment.comment.controller;

import com.qrpublic.apartment.comment.domain.CommentAttachmentPolicy;
import com.qrpublic.apartment.comment.exception.ApplicationException;
import com.qrpublic.apartment.comment.exception.CommentAttachmentException;
import com.qrpublic.apartment.comment.request.CreateCommentRequest;
import com.qrpublic.apartment.comment.request.EditCommentRequest;
import com.qrpublic.apartment.comment.response.CommentDTO;
import com.qrpublic.apartment.comment.service.CommentService;
import com.qrpublic.apartment.comment.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.PartEvent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Authenticated write half of the comment API. These paths are NOT in the
 * gateway permit-all list, so reaching them already required a valid JWT; the
 * author is taken ONLY from the gateway-forwarded X-User-ID header (inbound
 * values of that header are stripped by the gateway, so it cannot be forged) —
 * never from the body.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/comments")
public class CommentWriteController {

        private static final String USER_ID_HEADER = "X-User-ID";

        @Autowired
        CommentService commentService;

        /**
         * Aggregate attachment rule (3 files / 1 MB combined), enforced at the wire
         * edge.
         */
        @Autowired
        CommentAttachmentPolicy attachmentPolicy;

        /**
         * Posts a comment or a reply with 0..N image/file attachments. The multipart
         * body is drained event-by-event so the count and combined-size limits fire
         * while bytes flow, not after buffering; the domain re-checks the same policy
         * before any file is written. Author is taken ONLY from the forwarded header.
         */
        @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        public Mono<ResponseEntity<Object>> create(
                        @RequestBody Flux<PartEvent> parts,
                        @RequestHeader(value = USER_ID_HEADER, required = false) String caller) {
                return CommentUploadAccumulator.collect(parts, attachmentPolicy)
                                .flatMap(request -> Mono.fromCallable(() -> commentService.create(
                                                buildRequest(request.fields()), request.files(), caller))
                                                .subscribeOn(Schedulers.boundedElastic()))
                                .flatMap(result -> ResponseEntityConvertor
                                                .<CommentDTO>convertToMonoResponseEntity(result)
                                                .map(CommentWriteController::toObjectEntity))
                                .onErrorResume(CommentAttachmentException.class,
                                                error -> Mono.just(CommentAttachmentHttp.limitError(error,
                                                                attachmentPolicy)))
                                .onErrorResume(ApplicationException.class,
                                                error -> Mono.just(CommentAttachmentHttp.error(error)));
        }

        /**
         * Widens the typed success response to the error-body-generic create return
         * type.
         */
        private static ResponseEntity<Object> toObjectEntity(ResponseEntity<CommentDTO> response) {
                return ResponseEntity.status(response.getStatusCode()).body(response.getBody());
        }

        /** Author-only content edit. */
        @PutMapping("/{uuid}")
        public Mono<ResponseEntity<CommentDTO>> edit(
                        @PathVariable String uuid,
                        @RequestBody EditCommentRequest request,
                        @RequestHeader(value = USER_ID_HEADER, required = false) String caller) {
                return Mono.fromCallable(() -> commentService.edit(uuid, request, caller))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        /** Author-only soft delete; children stay reachable as a placeholder. */
        @DeleteMapping("/{uuid}")
        public Mono<ResponseEntity<Void>> delete(
                        @PathVariable String uuid,
                        @RequestHeader(value = USER_ID_HEADER, required = false) String caller) {
                return Mono.fromCallable(() -> commentService.delete(uuid, caller))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        private static CreateCommentRequest buildRequest(java.util.Map<String, String> fields) {
                CreateCommentRequest request = new CreateCommentRequest();
                request.setTargetType(fields.get("targetType"));
                request.setTargetId(fields.get("targetId"));
                request.setParentUuid(blankToNull(fields.get("parentUuid")));
                request.setContent(fields.get("content"));
                return request;
        }

        private static String blankToNull(String value) {
                return value == null || value.isBlank() ? null : value;
        }
}
