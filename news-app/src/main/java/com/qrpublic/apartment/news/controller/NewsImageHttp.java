package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.domain.MediaDownload;
import com.qrpublic.apartment.news.domain.MediaUploadPayload;
import com.qrpublic.apartment.news.entity.NewsMediaEntity;
import com.qrpublic.apartment.news.exception.ApplicationException;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import reactor.core.publisher.Mono;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Shared plumbing of the upload and download endpoints.
 *
 * <p>
 * Uploads are collected with a hard byte cap enforced WHILE the stream is read,
 * so an oversized file is refused before it can fill the heap or the disk.
 * Downloads are streamed from a {@link FileSystemResource}, which lets Spring's
 * {@code ResourceHttpMessageWriter} answer {@code Range} requests (206/416) for
 * video seeking without this service ever loading the clip.
 *
 * <p>
 * Cache policy is deliberately NOT immutable: a removed attachment or a deleted
 * post must stop being servable, and an immutable year-long cache would keep
 * serving it from the browser after the fact. Already-downloaded copies cannot
 * be recalled, which is why the plan documents that limit rather than
 * pretending
 * otherwise.
 */
final class NewsImageHttp {

    private NewsImageHttp() {
    }

    /**
     * Collects one uploaded file into memory, refusing anything above the cap
     * before it can fill the heap. Container and kind checks run later, in the
     * media domain.
     */
    static Mono<MediaUploadPayload> readCapped(FilePart file, long maxBytes) {
        MediaType contentType = file.headers().getContentType();
        return file.content()
                .reduce(new ByteArrayOutputStream(), (out, buffer) -> {
                    int readable = buffer.readableByteCount();
                    if (out.size() + (long) readable > maxBytes) {
                        DataBufferUtils.release(buffer);
                        throw new ApplicationException("The file is larger than the allowed limit.",
                                "UPLOAD_TOO_LARGE", 413);
                    }
                    byte[] chunk = new byte[readable];
                    buffer.read(chunk);
                    DataBufferUtils.release(buffer);
                    out.write(chunk, 0, readable);
                    return out;
                })
                .map(out -> new MediaUploadPayload(out.toByteArray(), file.filename(),
                        contentType == null ? null : contentType.toString()));
    }

    /** One attachment as a (possibly ranged) stream. */
    static ResponseEntity<Resource> mediaResponse(MediaDownload download) {
        NewsMediaEntity media = download.media();
        boolean inline = !"FILE".equals(media.getKind());
        ContentDisposition disposition = ContentDisposition
                .builder(inline ? "inline" : "attachment")
                .filename(media.getFileName() == null ? "file" : media.getFileName(),
                        StandardCharsets.UTF_8)
                .build();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(media.getMimeType()));
        headers.setContentDisposition(disposition);
        headers.set(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
        headers.set("X-Content-Type-Options", "nosniff");
        return ResponseEntity.ok()
                .headers(headers)
                .cacheControl(CacheControl.noStore())
                .body(new FileSystemResource(download.path()));
    }

    static <T> ResponseEntity<T> error(ApplicationException error) {
        return ApiErrors.of(error);
    }
}
