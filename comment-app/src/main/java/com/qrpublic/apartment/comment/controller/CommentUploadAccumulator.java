package com.qrpublic.apartment.comment.controller;

import com.qrpublic.apartment.comment.domain.CommentAttachmentPolicy;
import com.qrpublic.apartment.comment.domain.CommentUploadPayload;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.codec.multipart.FilePartEvent;
import org.springframework.http.codec.multipart.FormPartEvent;
import org.springframework.http.codec.multipart.PartEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Consumes the raw multipart event stream of a comment post so the aggregate
 * attachment limits are enforced WHILE the bytes flow. Reading
 * {@link PartEvent}
 * chunks directly (rather than collecting {@code FilePart}s) means an oversized
 * upload is refused at the first byte past the cap instead of after the
 * framework has buffered every part — the whole point of the limit.
 *
 * The count limit fires the moment a fourth file part opens; the combined-size
 * limit fires mid-stream; both release the offending buffer and cancel
 * upstream.
 * Nothing here touches the database — this is the wire edge.
 */
public final class CommentUploadAccumulator {

    /** The plain form fields (name -> value) plus the ordered file uploads. */
    public record Request(Map<String, String> fields, List<CommentUploadPayload> files) {
    }

    private final CommentAttachmentPolicy policy;
    private final Map<String, String> fields = new LinkedHashMap<>();
    private final List<CommentUploadPayload> files = new ArrayList<>();
    private final ByteArrayOutputStream fileBuffer = new ByteArrayOutputStream();

    private String fileName;
    private String contentType;
    private long currentFileBytes;
    private long totalFileBytes;
    private long metadataBytes;
    private boolean fileOpen;

    private CommentUploadAccumulator(CommentAttachmentPolicy policy) {
        this.policy = policy;
    }

    /** Drains the event stream, refusing the request as soon as a limit breaks. */
    public static Mono<Request> collect(Flux<PartEvent> events, CommentAttachmentPolicy policy) {
        CommentUploadAccumulator accumulator = new CommentUploadAccumulator(policy);
        return events
                .doOnNext(accumulator::consume)
                .doOnComplete(accumulator::finish)
                .then(Mono.fromSupplier(() -> new Request(accumulator.fields, accumulator.files)));
    }

    private void consume(PartEvent event) {
        if (event instanceof FormPartEvent form) {
            if (fileOpen) {
                commitFile();
            }
            appendField(form.name(), form.value());
            return;
        }
        if (event instanceof FilePartEvent file) {
            if (!fileOpen) {
                startFile(file);
            }
            DataBuffer buffer = file.content();
            try {
                appendBytes(buffer);
            } finally {
                DataBufferUtils.release(buffer);
            }
            if (file.isLast()) {
                commitFile();
            }
        }
    }

    private void startFile(FilePartEvent file) {
        // Reject on count before buffering a single byte of the offending file.
        if (files.size() >= policy.getMaxAttachments()) {
            throw policy.countExceeded();
        }
        fileOpen = true;
        fileName = file.filename();
        contentType = file.headers().getContentType() == null ? null
                : file.headers().getContentType().toString();
        currentFileBytes = 0L;
        fileBuffer.reset();
    }

    private void appendBytes(DataBuffer buffer) {
        int readable = buffer.readableByteCount();
        if (totalFileBytes + currentFileBytes + readable > policy.getMaxTotalFileBytes()) {
            throw policy.bytesExceeded();
        }
        if (readable > 0) {
            byte[] chunk = new byte[readable];
            buffer.read(chunk);
            fileBuffer.write(chunk, 0, readable);
            currentFileBytes += readable;
        }
    }

    private void commitFile() {
        fileOpen = false;
        if (currentFileBytes == 0L) {
            throw policy.malformed();
        }
        totalFileBytes += currentFileBytes;
        files.add(new CommentUploadPayload(fileBuffer.toByteArray(), fileName, contentType));
        fileName = null;
        contentType = null;
        currentFileBytes = 0L;
        fileBuffer.reset();
    }

    private void appendField(String name, String value) {
        if (name == null) {
            return;
        }
        int added = value == null ? 0 : value.length();
        if (metadataBytes + added > policy.getMaxMetadataBytes()) {
            throw policy.metadataTooLarge();
        }
        metadataBytes += added;
        fields.put(name, value == null ? "" : value);
    }

    private void finish() {
        if (fileOpen) {
            commitFile();
        }
    }
}
