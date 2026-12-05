package com.qrpublic.apartment.product;

import com.qrpublic.apartment.exception.ApplicationException;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePartEvent;
import org.springframework.http.codec.multipart.FormPartEvent;
import org.springframework.http.codec.multipart.PartEvent;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The wire edge of a product-media upload, driven through the real
 * {@link PartEvent} stream. What matters here is that the cap is enforced while
 * the bytes arrive: a limit that only fires after the body is buffered is a
 * limit
 * that has already been paid for in memory.
 */
class ProductMediaUploadAccumulatorTest {

    private static final DefaultDataBufferFactory BUFFERS = new DefaultDataBufferFactory();

    @Test
    void oneFilePartYieldsItsBytesAndWhatTheClientCalledThem() {
        ProductMediaUploadAccumulator.Upload upload = ProductMediaUploadAccumulator
                .collectOneFile(Flux.concat(form("requestUuid", "abc").flux(), file("photo.png", pngHead(12))),
                        policy(1_000))
                .block();

        assertThat(upload.fileName()).isEqualTo("photo.png");
        assertThat(upload.contentType()).isEqualTo(MediaType.IMAGE_PNG_VALUE);
        assertThat(upload.bytes()).hasSize(12);
    }

    @Test
    void chunksOfTheSameFileAreJoinedInOrder() {
        Flux<PartEvent> events = FilePartEvent.create("file", "a.png", MediaType.IMAGE_PNG,
                Flux.just(buffer(new byte[] { 1, 2 }), buffer(new byte[] { 3 }))).map(PartEvent.class::cast);

        ProductMediaUploadAccumulator.Upload upload = ProductMediaUploadAccumulator
                .collectOneFile(events, policy(1_000)).block();

        assertThat(upload.bytes()).containsExactly(1, 2, 3);
    }

    @Test
    void aSecondFileInTheSameRequestIsRefused() {
        Flux<PartEvent> events = Flux.concat(file("a.png", pngHead(4)), file("b.png", pngHead(4)));

        assertThatThrownBy(() -> ProductMediaUploadAccumulator.collectOneFile(events, policy(1_000)).block())
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("one file at a time");
    }

    @Test
    void bytesPastTheCapStopTheStreamImmediately() {
        // The cap is the video limit, and the first chunk already crosses it.
        Flux<PartEvent> events = file("big.mp4", new byte[8_000_000]);

        assertThatThrownBy(() -> ProductMediaUploadAccumulator.collectOneFile(events, policy(5_000_000)).block())
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("5 MB");
    }

    @Test
    void anEmptyOrMissingFileIsNotAnUpload() {
        assertThatThrownBy(() -> ProductMediaUploadAccumulator
                .collectOneFile(form("requestUuid", "abc").flux(), policy(1_000)).block())
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("A file is required");

        assertThatThrownBy(() -> ProductMediaUploadAccumulator
                .collectOneFile(file("empty.png", new byte[0]), policy(1_000)).block())
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("empty");
    }

    private static ProductMediaPolicy policy(long maxVideoBytes) {
        ProductMediaPolicy policy = new ProductMediaPolicy();
        ReflectionTestUtils.setField(policy, "maxImageBytes", 1_500_000L);
        ReflectionTestUtils.setField(policy, "maxVideoBytes", maxVideoBytes);
        ReflectionTestUtils.setField(policy, "maxAttachments", ProductMediaValidator.MAX_ATTACHMENTS);
        return policy;
    }

    private static Flux<PartEvent> file(String name, byte[] bytes) {
        return FilePartEvent.create("file", name, MediaType.IMAGE_PNG, Flux.just(buffer(bytes)))
                .map(PartEvent.class::cast);
    }

    private static Mono<PartEvent> form(String name, String value) {
        return FormPartEvent.create(name, value).map(PartEvent.class::cast);
    }

    private static DataBuffer buffer(byte[] bytes) {
        return BUFFERS.wrap(bytes);
    }

    /**
     * Bytes long enough to be counted, with a PNG head in case it is classified.
     */
    private static byte[] pngHead(int length) {
        byte[] bytes = new byte[length];
        Arrays.fill(bytes, (byte) 0x20);
        int[] head = { 0x89, 0x50, 0x4E, 0x47 };
        for (int i = 0; i < head.length && length > i; i++) {
            bytes[i] = (byte) head[i];
        }
        return bytes;
    }
}
