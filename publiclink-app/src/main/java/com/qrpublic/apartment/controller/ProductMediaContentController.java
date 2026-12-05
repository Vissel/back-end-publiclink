package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.product.ProductMediaAssetDomain;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.List;

/**
 * Serves product images and videos straight off the disk of this service.
 * <p>
 * This is the read half of moving media out of {@code picture.data}: a sale
 * page can point an {@code <img>} or {@code <video>} here instead of carrying
 * megabytes of base64 in its JSON. It therefore sits under
 * {@code /api/v1/publish/}, which the gateway permits without a token - a media
 * element cannot send an Authorization header, and a buyer browsing a public
 * link must see the seller's pictures. What protects an unrelated file is that
 * its uuid is unguessable and that
 * {@link ProductMediaAssetDomain#resolveForDownload} refuses an asset no
 * product ever adopted, so an abandoned upload never becomes a public host.
 * <p>
 * Byte ranges are the other reason this endpoint exists: a {@code <video>}
 * element starts with a {@code Range} probe, and answering it with the whole
 * file (or a 200 that ignores the header) is what makes mobile Safari refuse to
 * play. The file is streamed as a {@link Resource} (whole, or sliced for a
 * range), so serving a video never loads it into memory - which is the
 * regression
 * this whole change is meant to remove.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/publish/product-media")
public class ProductMediaContentController {

    /** Content under a random uuid is final: caching it for a year is free. */
    private static final String CACHE_CONTROL = "public, max-age=31536000, immutable";

    @Autowired
    private ProductMediaAssetDomain assetDomain;

    /**
     * Whole file, or the slice a player asked for. Also answers HEAD, whose body
     * WebFlux drops but whose length stays.
     * <p>
     * The bytes are handed over as a {@link Resource} and the range arithmetic is
     * left to {@code ResourceHttpMessageWriter}, which turns a {@code Range} into
     * a 206 with Content-Range and, for a file, streams it zero-copy instead of
     * copying it through the JVM. That is the whole point of the move off
     * {@code picture.data}, so the one case kept here is a range that cannot be
     * satisfied: the writer answers it 416 with no Content-Range, and RFC 9110
     * wants the size of the representation in that header.
     */
    @RequestMapping(value = "/{assetUuid}", method = { RequestMethod.GET, RequestMethod.HEAD })
    public Mono<ResponseEntity<Resource>> serve(
            @PathVariable String assetUuid,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        return Mono.fromCallable(() -> {
            ProductMediaAssetDomain.Download download = assetDomain.resolveForDownload(assetUuid);
            ResponseEntity<Resource> notModified = notModified(download, ifNoneMatch);
            if (notModified != null) {
                return notModified;
            }
            long length = download.asset().getSizeBytes();
            if (isBeyondEnd(rangeHeader, length)) {
                return unsatisfiable(download, length);
            }
            return base(download, length).<Resource>body(new FileSystemResource(download.file()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * True when the requested slice cannot start inside the file. A header that
     * cannot be parsed at all is not answered here: it is left to the writer, so
     * the answer is a plain range error rather than a 500 from a hand-rolled
     * parser disagreeing with the framework's.
     */
    private static boolean isBeyondEnd(String rangeHeader, long length) {
        if (rangeHeader == null || rangeHeader.isBlank()) {
            return false;
        }
        List<HttpRange> ranges;
        try {
            ranges = HttpRange.parseRanges(rangeHeader);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (ranges.isEmpty()) {
            return false;
        }
        // Only the first range matters: a browser seeking media asks for one, and
        // the writer would answer several as multipart/byteranges.
        HttpRange range = ranges.get(0);
        long start = range.getRangeStart(length);
        return start < 0 || start >= length || range.getRangeEnd(length) < start;
    }

    private static ResponseEntity<Resource> unsatisfiable(ProductMediaAssetDomain.Download download, long length) {
        return withCommonHeaders(download, ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE))
                .header(HttpHeaders.CONTENT_RANGE, "bytes */" + length)
                .<Resource>build();
    }

    /**
     * An asset whose bytes are unchanged for a year of caching is the easiest
     * possible conditional request: the stored checksum is the entity tag.
     */
    private static <T> ResponseEntity<T> notModified(ProductMediaAssetDomain.Download download,
            String ifNoneMatch) {
        String etag = etagOf(download);
        if (etag == null || ifNoneMatch == null) {
            return null;
        }
        for (String candidate : ifNoneMatch.split(",")) {
            if (candidate.trim().equalsIgnoreCase(etag)) {
                return withCommonHeaders(download, ResponseEntity.status(HttpStatus.NOT_MODIFIED)).<T>build();
            }
        }
        return null;
    }

    /**
     * A 200 for the whole file. {@code Accept-Ranges} and the rest of the shared
     * headers are added by {@link #withCommonHeaders}.
     */
    private static ResponseEntity.BodyBuilder base(ProductMediaAssetDomain.Download download, long contentLength) {
        return withCommonHeaders(download, ResponseEntity.ok().contentLength(contentLength));
    }

    private static ResponseEntity.BodyBuilder withCommonHeaders(ProductMediaAssetDomain.Download download,
            ResponseEntity.BodyBuilder builder) {
        ResponseEntity.BodyBuilder headers = builder
                .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header("X-Content-Type-Options", "nosniff");
        MediaType contentType = safeMediaType(download.asset().getMimeType());
        if (contentType != null) {
            headers = headers.contentType(contentType);
        }
        String etag = etagOf(download);
        return etag == null ? headers : headers.eTag(etag);
    }

    private static String etagOf(ProductMediaAssetDomain.Download download) {
        String sha256 = download.asset().getSha256();
        return sha256 == null || sha256.isBlank() ? null : "\"" + sha256 + "\"";
    }

    /** A bad stored MIME type must not fail the download; the bytes still play. */
    private static MediaType safeMediaType(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return null;
        }
        try {
            return MediaType.valueOf(mimeType);
        } catch (InvalidMediaTypeException e) {
            log.warn("Product media has an unusable stored mime type: {}", mimeType);
            return null;
        }
    }
}
