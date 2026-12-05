package com.qrpublic.apartment.product;

import com.qrpublic.apartment.exception.ApplicationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What may become product media, decided from the bytes rather than from what a
 * client claims. The inline base64 path only ever trusted a client-supplied
 * data
 * URI, so this is the rule that has to be pinned hardest: it is the one thing
 * standing between an upload endpoint and a renamed executable.
 */
class ProductMediaPolicyTest {

    private static final byte[] PNG = magic(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A);
    private static final byte[] JPEG = magic(0xFF, 0xD8, 0xFF, 0xE0);
    private static final byte[] GIF = ascii("GIF89a");
    private static final byte[] WEBP = riff("WEBP");
    private static final byte[] WEBM = magic(0x1A, 0x45, 0xDF, 0xA3);
    private static final byte[] MP4 = baseMedia("isom");
    private static final byte[] MOV = baseMedia("qt  ");
    private static final byte[] EXECUTABLE = ascii("MZ\u0000\u0003\u0000\u0000\u0004\u0000");

    private final ProductMediaPolicy policy = new ProductMediaPolicy();

    @BeforeEach
    void applyTheKnownLimits() {
        ReflectionTestUtils.setField(policy, "maxImageBytes", (long) ProductMediaValidator.MAX_IMAGE_BYTES);
        ReflectionTestUtils.setField(policy, "maxVideoBytes", (long) ProductMediaValidator.MAX_VIDEO_BYTES);
        ReflectionTestUtils.setField(policy, "maxAttachments", ProductMediaValidator.MAX_ATTACHMENTS);
    }

    @Test
    void everySupportedFormatIsNamedFromItsBytes() {
        assertThat(ProductMediaPolicy.mimeTypeOf(PNG)).isEqualTo("image/png");
        assertThat(ProductMediaPolicy.mimeTypeOf(JPEG)).isEqualTo("image/jpeg");
        assertThat(ProductMediaPolicy.mimeTypeOf(GIF)).isEqualTo("image/gif");
        assertThat(ProductMediaPolicy.mimeTypeOf(WEBP)).isEqualTo("image/webp");
        assertThat(ProductMediaPolicy.mimeTypeOf(WEBM)).isEqualTo("video/webm");
        assertThat(ProductMediaPolicy.mimeTypeOf(MP4)).isEqualTo("video/mp4");
        assertThat(ProductMediaPolicy.mimeTypeOf(MOV)).isEqualTo("video/quicktime");
    }

    @Test
    void anExecutableRenamedToPngIsRefused() {
        assertRefused(EXECUTABLE);
        assertRefused(new byte[0]);
        assertRefused(null);
        // A RIFF blob without the WEBP marker at offset 8 proves nothing.
        assertRefused(riff("XXXX"));
    }

    @Test
    void imagesClassifyAsImagesWhateverTheClientDeclared() {
        ProductMediaPolicy.MediaKind kind = policy.classify(PNG, "photo.bin", "application/octet-stream");
        assertThat(kind.mediaType()).isEqualTo(ProductMediaValidator.IMAGE);
        assertThat(kind.mimeType()).isEqualTo("image/png");
        assertThat(kind.extension()).isEqualTo("png");
        assertThat(policy.classify(JPEG, "a.jpg", null).mimeType()).isEqualTo("image/jpeg");
    }

    @Test
    void aHintOnlyNamesAnAmbiguousContainerAndNeverLeavesItsFamily() {
        // An ISO base-media file is mp4 unless something says quicktime, and the
        // bytes alone already distinguish webm from both.
        assertThat(policy.classify(MP4, "clip.mp4", "video/mp4").mimeType()).isEqualTo("video/mp4");
        assertThat(policy.classify(MOV, "clip.bin", null).mimeType()).isEqualTo("video/quicktime");
        assertThat(policy.classify(MP4, "clip.mov", null).mimeType()).isEqualTo("video/quicktime");
        assertThat(policy.classify(MP4, "clip.webm", null).mimeType()).isEqualTo("video/mp4");
        assertThat(policy.classify(WEBM, "clip.mp4", null).mimeType()).isEqualTo("video/webm");
        assertThat(policy.classify(WEBM, null, "image/png").mimeType()).isEqualTo("video/webm");
        assertThat(policy.classify(MP4, null, "image/png").mediaType()).isEqualTo(ProductMediaValidator.VIDEO);
    }

    @Test
    void videoBytesAreVideo() {
        ProductMediaPolicy.MediaKind kind = policy.classify(WEBM, "clip.webm", null);
        assertThat(kind.mediaType()).isEqualTo(ProductMediaValidator.VIDEO);
        assertThat(kind.extension()).isEqualTo("webm");
    }

    @Test
    void sizeIsCheckedOnTheDecodedBytesOfItsOwnKind() {
        policy.requireSize(ProductMediaValidator.IMAGE, ProductMediaValidator.MAX_IMAGE_BYTES);
        policy.requireSize(ProductMediaValidator.VIDEO, ProductMediaValidator.MAX_VIDEO_BYTES);

        assertThatThrownBy(() -> policy.requireSize(ProductMediaValidator.IMAGE,
                ProductMediaValidator.MAX_IMAGE_BYTES + 1))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("1.5 MB");
        assertThatThrownBy(() -> policy.requireSize(ProductMediaValidator.VIDEO,
                ProductMediaValidator.MAX_VIDEO_BYTES + 1))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("5 MB");
        assertThatThrownBy(() -> policy.requireSize(ProductMediaValidator.IMAGE, 0))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("empty");
    }

    @Test
    void limitsAreReportedInDecimalMegabytes() {
        assertThat(ProductMediaPolicy.humanLimit(1_500_000)).isEqualTo("1.5 MB");
        assertThat(ProductMediaPolicy.humanLimit(5_000_000)).isEqualTo("5 MB");
        assertThat(ProductMediaPolicy.humanLimit(1_000_000)).isEqualTo("1 MB");
    }

    private void assertRefused(byte[] head) {
        assertThatThrownBy(() -> policy.classify(head, "x.png", "image/png"))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("not a supported image or video");
    }

    /** A signature followed by padding, as a real file head looks. */
    private static byte[] magic(int... bytes) {
        byte[] head = new byte[ProductMediaPolicy.SNIFF_BYTES];
        for (int i = 0; i < bytes.length; i++) {
            head[i] = (byte) bytes[i];
        }
        return head;
    }

    private static byte[] ascii(String text) {
        byte[] head = new byte[ProductMediaPolicy.SNIFF_BYTES];
        writeAscii(head, 0, text);
        return head;
    }

    /** A RIFF container whose fourcc at offset 8 is the given marker. */
    private static byte[] riff(String fourcc) {
        byte[] head = new byte[ProductMediaPolicy.SNIFF_BYTES];
        writeAscii(head, 0, "RIFF");
        writeAscii(head, 8, fourcc);
        return head;
    }

    /**
     * An ISO base-media file: size, the ftyp marker, then the brand at offset 8.
     */
    private static byte[] baseMedia(String brand) {
        byte[] head = new byte[ProductMediaPolicy.SNIFF_BYTES];
        head[3] = 0x18;
        writeAscii(head, 4, "ftyp");
        writeAscii(head, 8, brand);
        return head;
    }

    private static void writeAscii(byte[] head, int offset, String text) {
        System.arraycopy(text.getBytes(StandardCharsets.US_ASCII), 0, head, offset, text.length());
    }
}
