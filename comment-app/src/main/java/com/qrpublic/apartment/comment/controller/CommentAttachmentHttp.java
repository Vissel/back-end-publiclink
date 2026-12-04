package com.qrpublic.apartment.comment.controller;

import com.qrpublic.apartment.comment.core.model.AttachmentKind;
import com.qrpublic.apartment.comment.core.model.CommentAttachmentModel;
import com.qrpublic.apartment.comment.domain.CommentAttachmentPolicy;
import com.qrpublic.apartment.comment.domain.CommentDownload;
import com.qrpublic.apartment.comment.domain.CommentUploadPayload;
import com.qrpublic.apartment.comment.exception.ApplicationException;
import com.qrpublic.apartment.comment.exception.CommentAttachmentException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import reactor.core.publisher.Mono;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shared plumbing of the attachment endpoints: reading multipart uploads with
 * a hard byte cap, and turning stored bytes into a download response (inline
 * for images, attachment for documents). Ported from chat-app.
 */
final class CommentAttachmentHttp {

    private CommentAttachmentHttp() {
    }

    /**
     * Collects one uploaded file into memory, refusing anything above the cap
     * before it can fill the heap or the disk. The per-kind limit and the
     * content checks run later, in the attachment domain.
     */
    static Mono<CommentUploadPayload> readCapped(FilePart file, int maxBytes) {
        MediaType contentType = file.headers().getContentType();
        return file.content()
                .reduce(new ByteArrayOutputStream(), (out, buffer) -> {
                    int readable = buffer.readableByteCount();
                    if (out.size() + readable > maxBytes) {
                        DataBufferUtils.release(buffer);
                        throw new ApplicationException("The file is larger than the allowed limit.", 413);
                    }
                    byte[] chunk = new byte[readable];
                    buffer.read(chunk);
                    DataBufferUtils.release(buffer);
                    out.write(chunk, 0, readable);
                    return out;
                })
                .map(out -> new CommentUploadPayload(out.toByteArray(), file.filename(),
                        contentType == null ? null : contentType.toString()));
    }

    static ResponseEntity<byte[]> downloadResponse(CommentDownload download) {
        CommentAttachmentModel attachment = download.attachment();
        boolean inline = attachment.getKind() == AttachmentKind.IMAGE;
        String encodedName = URLEncoder.encode(attachment.getFileName(), StandardCharsets.UTF_8)
                .replace("+", "%20");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(attachment.getMimeType()));
        headers.setContentLength(download.bytes().length);
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                (inline ? "inline" : "attachment") + "; filename=\"" + encodedName + "\"; filename*=UTF-8''"
                        + encodedName);
        // Immutable content: the uuid in the URL never changes meaning.
        headers.setCacheControl("public, max-age=31536000, immutable");
        return ResponseEntity.ok().headers(headers).body(download.bytes());
    }

    static <T> ResponseEntity<T> error(ApplicationException error) {
        return ResponseEntity.status(error.getErrorCode()).<T>build();
    }

    /**
     * Attachment-limit failures answer with a stable JSON body so the composer
     * can localise the exact rule that broke ({@code code}) rather than guess
     * from an empty 4xx. Count is a 400, combined size a 413, type a 415.
     */
    static ResponseEntity<Object> limitError(CommentAttachmentException error,
            CommentAttachmentPolicy policy) {
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("maxAttachments", policy.getMaxAttachments());
        limits.put("maxTotalBytes", policy.getMaxTotalFileBytes());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", error.getCode());
        body.put("message", error.getErrorMessage());
        body.put("limits", limits);
        return ResponseEntity.<Object>status(error.getErrorCode()).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
