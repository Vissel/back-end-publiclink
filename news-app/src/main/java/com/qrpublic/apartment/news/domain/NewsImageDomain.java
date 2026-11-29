package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.core.model.ImageModel;
import com.qrpublic.apartment.news.exception.ApplicationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Image payloads of news posts: what may enter a post, where the bytes live
 * and how big the picture actually is.
 *
 * The safety policy is comment-app's, narrowed to images: an ALLOW-LIST
 * (PNG/JPEG/WebP/GIF), magic-byte verification of the actual bytes —
 * executables, scripts, archives, documents and SVG (script-bearing) are
 * refused outright. Bytes are written under {@code news.upload-dir} named by
 * a random storage key; the sender's file name is kept sanitised for display
 * only, so a hostile name can never become a path. Post images are publicly
 * downloadable by their unguessable uuid, because news reading is public.
 *
 * The one addition over comment-app: the natural pixel dimensions are read
 * WITHOUT decoding the whole image (ImageIO's ImageReader reports them from
 * the header alone), and they are what the frontend collage layout is
 * computed from. A format this JVM cannot decode (WebP without a plugin)
 * stores 0x0 and the frontend falls back to its default cell shape — the
 * upload itself never fails over a missing reader.
 */
@Slf4j
@Component
public class NewsImageDomain {

    /** Images render inline in the collage; nothing else may enter a post. */
    private static final Map<String, String> IMAGE_MIMES = Map.of(
            "png", "image/png",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "webp", "image/webp",
            "gif", "image/gif");

    private static final Map<String, String> MIME_EXTENSIONS = Map.of(
            "image/png", "png",
            "image/jpeg", "jpg",
            "image/webp", "webp",
            "image/gif", "gif");

    private static final int MAX_NAME_LENGTH = 200;

    @Value("${news.upload-dir:}")
    private String configuredUploadDir;

    @Value("${news.max-image-bytes:8388608}")
    private long maxImageBytes;

    /**
     * Validates one upload, reads its dimensions and writes it to disk. The
     * returned model has no post id yet: the caller stores the post first,
     * then the metadata row through the core layer, so a refused upload never
     * leaves a half post behind.
     */
    public ImageModel store(byte[] bytes, String originalName, String contentType) {
        if (bytes == null || bytes.length == 0) {
            throw new ApplicationException("The uploaded file is empty.", 400);
        }
        String fileName = sanitizeName(originalName, contentType);
        String extension = extensionOf(fileName);
        if (extension == null || !IMAGE_MIMES.containsKey(extension)) {
            throw new ApplicationException(
                    "This file type is not allowed. Images: PNG, JPEG, WebP, GIF.", 415);
        }
        if (bytes.length > maxImageBytes) {
            throw new ApplicationException(
                    "The image is larger than the " + (maxImageBytes / (1024 * 1024)) + " MB limit.", 413);
        }
        verifyMagic(extension, bytes);
        int[] dimensions = readDimensions(bytes);

        String storageKey = UUID.randomUUID() + "." + extension;
        try {
            Files.write(resolveNew(storageKey), bytes);
        } catch (IOException e) {
            log.error("Unable to store news image {}: {}", storageKey, e.getMessage());
            throw new ApplicationException("Unable to store the uploaded file.", 500);
        }

        ImageModel model = new ImageModel();
        model.setFileName(fileName);
        model.setMimeType(IMAGE_MIMES.get(extension));
        model.setSizeBytes((long) bytes.length);
        model.setWidthPx(dimensions[0]);
        model.setHeightPx(dimensions[1]);
        model.setStorageKey(storageKey);
        log.info("News image stored: key={}, bytes={}, {}x{}",
                storageKey, bytes.length, dimensions[0], dimensions[1]);
        return model;
    }

    /**
     * Reads the bytes back for a download; a missing file is a 404, not a
     * crash.
     */
    public byte[] load(String storageKey) {
        Path file = resolveExisting(storageKey);
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            log.error("Unable to read news image {}: {}", storageKey, e.getMessage());
            throw new ApplicationException("Unable to read the stored file.", 500);
        }
    }

    // ------------------------------------------------------------------ policy

    /**
     * Container formats must prove their type: an .exe renamed to .png is
     * refused here, before anything touches the disk.
     */
    private static void verifyMagic(String extension, byte[] bytes) {
        boolean ok = switch (extension) {
            case "png" -> startsWith(bytes, 0x89, 0x50, 0x4E, 0x47);
            case "jpg", "jpeg" -> startsWith(bytes, 0xFF, 0xD8, 0xFF);
            case "gif" -> startsWithAscii(bytes, "GIF8");
            case "webp" -> startsWithAscii(bytes, "RIFF") && bytes.length > 11
                    && startsWithAsciiAt(bytes, 8, "WEBP");
            default -> false;
        };
        if (!ok) {
            throw new ApplicationException("The file content does not match its extension: " + extension, 415);
        }
    }

    /** Header-only dimension probe; {0, 0} when no reader can decode it. */
    private static int[] readDimensions(byte[] bytes) {
        try (ImageInputStream stream = ImageIO.createImageInputStream(new java.io.ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                return new int[] { 0, 0 };
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                return new int[] { reader.getWidth(0), reader.getHeight(0) };
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Dimension probe failed ({}); storing 0x0", e.getMessage());
            return new int[] { 0, 0 };
        }
    }

    private static boolean startsWith(byte[] bytes, int... signature) {
        if (bytes.length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if ((bytes[i] & 0xFF) != signature[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean startsWithAscii(byte[] bytes, String prefix) {
        return startsWithAsciiAt(bytes, 0, prefix);
    }

    private static boolean startsWithAsciiAt(byte[] bytes, int offset, String prefix) {
        if (bytes.length < offset + prefix.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (bytes[offset + i] != (byte) prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------- names

    /**
     * Strips everything a file name could smuggle in (path separators, control
     * chars); a paste without a name falls back to one derived from its MIME.
     */
    private static String sanitizeName(String originalName, String contentType) {
        String base = originalName == null ? "" : originalName;
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        base = base.replaceAll("[\\p{Cntrl}]", "").trim();
        if (base.length() > MAX_NAME_LENGTH) {
            base = base.substring(0, MAX_NAME_LENGTH);
        }
        if (!base.isEmpty() && IMAGE_MIMES.containsKey(extensionOf(base))) {
            return base;
        }
        String mime = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT).split(";")[0].trim();
        String fromMime = MIME_EXTENSIONS.get(mime);
        if (fromMime != null) {
            return "image." + fromMime;
        }
        if (!base.isEmpty()) {
            return base;
        }
        throw new ApplicationException("The uploaded file has no usable name.", 400);
    }

    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return null;
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    // ----------------------------------------------------------------- storage

    private Path root() {
        String base = configuredUploadDir == null || configuredUploadDir.isBlank()
                ? System.getProperty("java.io.tmpdir") + "/publiclink-news-uploads"
                : configuredUploadDir.trim();
        Path dir = Paths.get(base).toAbsolutePath().normalize();
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new ApplicationException("News upload directory is not writable: " + dir, 500);
        }
        return dir;
    }

    private Path resolveNew(String storageKey) {
        return root().resolve(storageKey).normalize();
    }

    private Path resolveExisting(String storageKey) {
        Path dir = root();
        Path file = dir.resolve(storageKey == null ? "" : storageKey).normalize();
        if (!file.startsWith(dir) || !Files.isRegularFile(file)) {
            throw new ApplicationException("Image not found on disk.", 404);
        }
        return file;
    }
}
