package com.qrpublic.apartment.comment.controller;

import com.qrpublic.apartment.comment.domain.CommentAttachmentPolicy;
import com.qrpublic.apartment.comment.exception.CommentAttachmentException;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePartEvent;
import org.springframework.http.codec.multipart.FormPartEvent;
import org.springframework.http.codec.multipart.PartEvent;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The wire-edge limits of comment uploads, driven through the real
 * {@link PartEvent} stream: the count fires on a fourth file, the combined-size
 * fires mid-byte-stream, and well-formed requests yield ordered files plus the
 * plain form fields the composer sends.
 */
class CommentUploadAccumulatorTest {

    private static final DefaultDataBufferFactory BUFFERS = new DefaultDataBufferFactory();

    private final CommentAttachmentPolicy policy = new CommentAttachmentPolicy(3, 1_000_000L, 65_536L, 8);

    @Test
    void collectsFieldsAndFilesInOrder() {
        Flux<PartEvent> events = Flux.concat(
                FormPartEvent.create("targetId", "42").map(PartEvent.class::cast),
                file("a.png", 3),
                file("b.png", 4));

        CommentUploadAccumulator.Request request = CommentUploadAccumulator.collect(events, policy).block();

        assertEquals("42", request.fields().get("targetId"));
        assertEquals(2, request.files().size());
        assertEquals("a.png", request.files().get(0).fileName());
        assertEquals(3, request.files().get(0).bytes().length);
        assertEquals(4, request.files().get(1).bytes().length);
    }

    @Test
    void aFourthFileIsRefusedByCount() {
        Flux<PartEvent> events = Flux.concat(
                file("a.png", 1), file("b.png", 1), file("c.png", 1), file("d.png", 1));

        CommentAttachmentException error = assertThrows(CommentAttachmentException.class,
                () -> CommentUploadAccumulator.collect(events, policy).block());
        assertEquals(CommentAttachmentPolicy.COUNT_EXCEEDED, error.getCode());
    }

    @Test
    void combinedBytesOverTheCapAreRefusedMidStream() {
        CommentAttachmentPolicy tiny = new CommentAttachmentPolicy(3, 10L, 65_536L, 8);
        Flux<PartEvent> events = file("big.png", 20);

        CommentAttachmentException error = assertThrows(CommentAttachmentException.class,
                () -> CommentUploadAccumulator.collect(events, tiny).block());
        assertEquals(CommentAttachmentPolicy.BYTES_EXCEEDED, error.getCode());
    }

    @Test
    void exactlyTheCapAcrossThreeFilesIsAccepted() {
        CommentAttachmentPolicy tiny = new CommentAttachmentPolicy(3, 10L, 65_536L, 8);
        Flux<PartEvent> events = Flux.concat(file("a.png", 5), file("b.png", 3), file("c.png", 2));

        List<?> files = CommentUploadAccumulator.collect(events, tiny).block().files();
        assertEquals(3, files.size());
    }

    private static Flux<PartEvent> file(String name, int size) {
        return FilePartEvent.create("files", name, MediaType.IMAGE_PNG,
                Flux.just(buffer(size))).map(PartEvent.class::cast);
    }

    private static DataBuffer buffer(int size) {
        return BUFFERS.wrap(new byte[size]);
    }
}
