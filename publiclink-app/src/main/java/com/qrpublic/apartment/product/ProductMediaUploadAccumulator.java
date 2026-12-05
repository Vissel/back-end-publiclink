package com.qrpublic.apartment.product;

import com.qrpublic.apartment.exception.ApplicationException;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.codec.multipart.FilePartEvent;
import org.springframework.http.codec.multipart.PartEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.ByteArrayOutputStream;

/**
 * Drains the multipart body of one product-media upload while the limits are
 * still enforceable.
 * <p>
 * The bytes are read straight off the {@link PartEvent} stream instead of
 * collecting a {@code FilePart}, so a 200 MB upload is refused at the first
 * byte
 * past the cap rather than after the framework has spooled the whole thing -
 * which is the entire point of the limit. Everything is buffered in memory up
 * to
 * that cap (one file, at most the video limit) so no blocking disk write ever
 * happens on a reactor thread; the file is written later, on the
 * bounded-elastic
 * scheduler.
 */
public final class ProductMediaUploadAccumulator {

    /** One accepted file: its bytes, its sender-supplied name and MIME type. */
    public record Upload(byte[] bytes, String fileName, String contentType) {
    }

    private final ProductMediaPolicy policy;
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

    private String fileName;
    private String contentType;
    private long fileBytes;
    private boolean fileOpen;
    private int fileParts;

    private ProductMediaUploadAccumulator(ProductMediaPolicy policy) {
        this.policy = policy;
    }

    /** Exactly one non-empty file part, or a structured failure. */
    public static Mono<Upload> collectOneFile(Flux<PartEvent> events, ProductMediaPolicy policy) {
        ProductMediaUploadAccumulator accumulator = new ProductMediaUploadAccumulator(policy);
        return events
                .doOnNext(accumulator::consume)
                .doOnComplete(accumulator::finish)
                .then(Mono.fromSupplier(accumulator::result));
    }

    private void consume(PartEvent event) {
        if (event instanceof FilePartEvent file) {
            if (!fileOpen) {
                startFile(file);
            }
            DataBuffer chunk = file.content();
            try {
                append(chunk);
            } finally {
                DataBufferUtils.release(chunk);
            }
            if (file.isLast()) {
                fileOpen = false;
            }
        }
        // Plain form fields are ignored on purpose: the request's identity comes
        // from the query string and the caller header, never from the body.
    }

    private void startFile(FilePartEvent file) {
        if (fileParts >= 1) {
            throw new ApplicationException("Upload one file at a time.", 400);
        }
        fileParts++;
        fileOpen = true;
        fileName = file.filename();
        contentType = file.headers().getContentType() == null
                ? null
                : file.headers().getContentType().toString();
    }

    private void append(DataBuffer chunk) {
        int readable = chunk.readableByteCount();
        if (fileBytes + readable > policy.maxUploadBytes()) {
            throw new ApplicationException(
                    "The file is larger than the "
                            + ProductMediaPolicy.humanLimit(policy.maxUploadBytes()) + " limit.",
                    413);
        }
        if (readable > 0) {
            byte[] bytes = new byte[readable];
            chunk.read(bytes);
            buffer.write(bytes, 0, readable);
            fileBytes += readable;
        }
    }

    private void finish() {
        // A request that carried no file at all is answered by result(), which
        // names the real problem; this one is a file part that arrived empty.
        if (fileParts > 0 && fileBytes == 0L) {
            throw new ApplicationException("The uploaded file is empty.", 400);
        }
    }

    private Upload result() {
        if (fileParts == 0 || fileBytes == 0L) {
            throw new ApplicationException("A file is required.", 400);
        }
        return new Upload(buffer.toByteArray(), fileName, contentType);
    }
}
