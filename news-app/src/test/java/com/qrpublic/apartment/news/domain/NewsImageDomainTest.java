package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.core.model.ImageModel;
import com.qrpublic.apartment.news.exception.ApplicationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The upload policy of the image domain: the allow-list plus magic bytes
 * refuse anything that is not a real picture, the header-only probe reports
 * the natural dimensions the collage layout is computed from, and the size
 * cap aborts before the disk is touched.
 */
class NewsImageDomainTest {

    @TempDir
    Path tempDir;

    private NewsImageDomain domain;

    @BeforeEach
    void setUp() {
        domain = new NewsImageDomain();
        ReflectionTestUtils.setField(domain, "configuredUploadDir", tempDir.toString());
        ReflectionTestUtils.setField(domain, "maxImageBytes", 8_388_608L);
    }

    @Test
    void pngStoresWithItsRealDimensions() throws IOException {
        byte[] png = pngBytes(40, 8);
        ImageModel model = domain.store(png, "photo.png", "image/png");

        assertEquals("image/png", model.getMimeType());
        assertEquals(40, model.getWidthPx());
        assertEquals(8, model.getHeightPx());
        assertEquals(png.length, model.getSizeBytes());
        assertTrue(model.getStorageKey().endsWith(".png"));
        // Bytes really landed under the configured directory.
        assertTrue(java.nio.file.Files.isRegularFile(tempDir.resolve(model.getStorageKey())));
    }

    @Test
    void renamedExecutableIsRefusedByMagicBytes() {
        byte[] notPng = "MZ this is a windows binary".getBytes(StandardCharsets.UTF_8);
        ApplicationException error = assertThrows(ApplicationException.class,
                () -> domain.store(notPng, "virus.png", "image/png"));
        assertEquals(415, error.getErrorCode());
    }

    @Test
    void svgIsNotOnTheAllowList() {
        byte[] svg = "<svg xmlns='http://www.w3.org/2000/svg'/>".getBytes(StandardCharsets.UTF_8);
        ApplicationException error = assertThrows(ApplicationException.class,
                () -> domain.store(svg, "draw.svg", "image/svg+xml"));
        assertEquals(415, error.getErrorCode());
    }

    @Test
    void emptyUploadIsRefused() {
        ApplicationException error = assertThrows(ApplicationException.class,
                () -> domain.store(new byte[0], "x.png", "image/png"));
        assertEquals(400, error.getErrorCode());
    }

    @Test
    void oversizedImageIsRefusedBeforeDisk() {
        ReflectionTestUtils.setField(domain, "maxImageBytes", 16L);
        byte[] png = new byte[64];
        // PNG signature first so the size refusal (413) wins over the magic check.
        System.arraycopy(new byte[] { (byte) 0x89, 0x50, 0x4E, 0x47 }, 0, png, 0, 4);
        ApplicationException error = assertThrows(ApplicationException.class,
                () -> domain.store(png, "big.png", "image/png"));
        assertEquals(413, error.getErrorCode());
    }

    @Test
    void webpWithoutAReaderStoresZeroDimensionsNotAFailure() {
        // RIFF....WEBP is a valid container header; the JDK has no WebP
        // reader, so the probe must degrade to 0x0, the upload must succeed.
        byte[] webp = new byte[24];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, webp, 0, 4);
        System.arraycopy("WEBP".getBytes(StandardCharsets.US_ASCII), 0, webp, 8, 4);
        ImageModel model = domain.store(webp, "banner.webp", "image/webp");

        assertEquals("image/webp", model.getMimeType());
        assertEquals(0, model.getWidthPx());
        assertEquals(0, model.getHeightPx());
    }

    @Test
    void pathTraversalInNameNeverReachesTheDisk() {
        byte[] png = pngBytesQuietly(2, 2);
        ImageModel model = domain.store(png, "../../etc/evil.png", "image/png");
        // The stored name is sanitised and the key is a random uuid, so the
        // original can never steer the path.
        assertTrue(model.getStorageKey().matches("[0-9a-f-]{36}\\.png"));
    }

    private static byte[] pngBytes(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static byte[] pngBytesQuietly(int width, int height) {
        try {
            return pngBytes(width, height);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
