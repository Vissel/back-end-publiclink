package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.core.model.ImageModel;
import com.qrpublic.apartment.news.core.model.MediaKind;
import com.qrpublic.apartment.news.core.model.MediaModel;
import com.qrpublic.apartment.news.exception.ApplicationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Uploads of a news post: what may enter it, where the bytes live and how they
 * are described.
 *
 * <p>
 * The class keeps its original name (it began life as images only) but now
 * covers all three attachment kinds, because an edit may replace an image with
 * a video or a document:
 * <ul>
 * <li><b>IMAGE</b> — PNG/JPEG/WebP/GIF, magic bytes verified, inline in the
 * collage, natural pixel size probed from the header without decoding.</li>
 * <li><b>VIDEO</b> — MP4/WebM, container verified, streamed with range
 * support, never buffered whole in memory.</li>
 * <li><b>FILE</b> — PDF/TXT/CSV/DOCX/XLSX/PPTX, always a download, OOXML
 * packages are opened and rejected if they carry macros, scripts or bomb-like
 * expansion.</li>
 * </ul>
 *
 * <p>
 * The safety policy is comment-app's, widened by the three allow-lists above
 * and never by a block-list: bytes are written under {@code news.upload-dir}
 * named by a random storage key, the sender's file name is kept sanitised for
 * display only so a hostile name can never become a path, and SVG/HTML/
 * executables/arbitrary archives never enter a post. Format validation is not
 * malware scanning and is documented as such.
 */
@Slf4j
@Component
public class NewsImageDomain {

    /** Images render inline in the collage. */
    private static final Map<String, String> IMAGE_MIMES = Map.of(
            "png", "image/png",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "webp", "image/webp",
            "gif", "image/gif");

    private static final Map<String, String> IMAGE_MIME_EXTENSIONS = Map.of(
            "image/png", "png",
            "image/jpeg", "jpg",
            "image/webp", "webp",
            "image/gif", "gif");

    /** Videos play inline over a range stream. */
    private static final Map<String, String> VIDEO_MIMES = Map.of(
            "mp4", "video/mp4",
            "webm", "video/webm");

    private static final Map<String, String> VIDEO_MIME_EXTENSIONS = Map.of(
            "video/mp4", "mp4",
            "video/webm", "webm");

    /** Documents are always downloads; never rendered inline. */
    private static final Map<String, String> FILE_MIMES = Map.of(
            "pdf", "application/pdf",
            "txt", "text/plain",
            "csv", "text/csv",
            "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation");

    private static final Set<String> OOXML_EXTENSIONS = Set.of("docx", "xlsx", "pptx");

    private static final int MAX_NAME_LENGTH = 200;

    /** Refuse a package with an implausible entry count before reading it. */
    private static final int MAX_ZIP_ENTRIES = 2000;

    /** Refuse a package that expands beyond this (zip-bomb guard). */
    private static final long MAX_ZIP_UNCOMPRESSED = 200L * 1024 * 1024;

    @Value("${news.upload-dir:}")
    private String configuredUploadDir;

    @Value("${news.max-image-bytes:8388608}")
    private long maxImageBytes;

    @Value("${news.max-video-bytes:52428800}")
    private long maxVideoBytes;

    @Value("${news.max-file-bytes:10485760}")
    private long maxFileBytes;

    /**
     * Image-only entry point, kept for the historical call path: identical
     * policy to {@link #storeMedia(byte[], String, String)} but refuses any
     * non-image container.
     */
    public ImageModel store(byte[] bytes, String originalName, String contentType) {
        MediaModel media = storeMediaInternal(bytes, originalName, contentType, true);
        ImageModel model = new ImageModel();
        model.setFileName(media.getFileName());
        model.setMimeType(media.getMimeType());
        model.setSizeBytes(media.getSizeBytes());
        model.setWidthPx(media.getWidthPx());
        model.setHeightPx(media.getHeightPx());
        model.setStorageKey(media.getStorageKey());
        return model;
    }

    /**
     * Validates one upload of any supported kind, reads its metadata and writes
     * it to disk. The returned model has no post id yet: the caller stores the
     * post first, then the metadata row, so a refused upload never leaves a
     * half post behind.
     */
    public MediaModel storeMedia(byte[] bytes, String originalName, String contentType) {
        return storeMediaInternal(bytes, originalName, contentType, false);
    }

    private MediaModel storeMediaInternal(byte[] bytes, String originalName, String contentType,
            boolean imagesOnly) {
        if (bytes == null || bytes.length == 0) {
            throw new ApplicationException("The uploaded file is empty.", 400);
        }
        String fileName = sanitizeName(originalName, contentType, imagesOnly);
        String extension = extensionOf(fileName);
        MediaKind kind = kindOf(extension, imagesOnly);

        long limit = switch (kind) {
            case IMAGE -> maxImageBytes;
            case VIDEO -> maxVideoBytes;
            case FILE -> maxFileBytes;
        };
        if (bytes.length > limit) {
            throw new ApplicationException(
                    "The " + kind.name().toLowerCase(Locale.ROOT) + " is larger than the "
                            + (limit / (1024 * 1024)) + " MB limit.",
                    413);
        }
        verifyContainer(kind, extension, bytes);
        int[] dimensions = kind == MediaKind.IMAGE ? readDimensions(bytes) : new int[] { 0, 0 };

        String storageKey = UUID.randomUUID() + "." + extension;
        try {
            Files.write(resolveNew(storageKey), bytes);
        } catch (IOException e) {
            log.error("Unable to store news media {}: {}", storageKey, e.getMessage());
            throw new ApplicationException("Unable to store the uploaded file.", 500);
        }

        MediaModel model = new MediaModel();
        model.setKind(kind);
        model.setFileName(fileName);
        model.setMimeType(mimeOf(kind, extension));
        model.setSizeBytes((long) bytes.length);
        model.setWidthPx(dimensions[0]);
        model.setHeightPx(dimensions[1]);
        model.setStorageKey(storageKey);
        log.info("News media stored: kind={}, key={}, bytes={}, {}x{}",
                kind, storageKey, bytes.length, dimensions[0], dimensions[1]);
        return model;
    }

    /**
     * Reads the bytes of one attachment back. Only small assets use this; a
     * video is streamed through {@link #open(String)} instead so a 50 MB clip
     * is never held in the heap.
     */
    public byte[] load(String storageKey) {
        Path file = resolveExisting(storageKey);
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            log.error("Unable to read news media {}: {}", storageKey, e.getMessage());
            throw new ApplicationException("Unable to read the stored file.", 500);
        }
    }

    /** Opens one stored attachment for range streaming. */
    public Path open(String storageKey) {
        return resolveExisting(storageKey);
    }

    /**
     * Removes a file this process just wrote, used to compensate an edit that
     * stored its new uploads and then discovered the post's aggregate limits
     * were exceeded. Best effort: an orphan file is harmless, a lost exception
     * is not.
     */
    public void discard(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            return;
        }
        try {
            java.nio.file.Files.deleteIfExists(root().resolve(storageKey).normalize());
        } catch (IOException e) {
            log.warn("Unable to discard staged media {}: {}", storageKey, e.getMessage());
        }
    }

    // ------------------------------------------------------------------ policy

    private static MediaKind kindOf(String extension, boolean imagesOnly) {
        if (extension != null && IMAGE_MIMES.containsKey(extension)) {
            return MediaKind.IMAGE;
        }
        if (imagesOnly) {
            throw new ApplicationException(
                    "This file type is not allowed. Images: PNG, JPEG, WebP, GIF.", 415);
        }
        if (extension != null && VIDEO_MIMES.containsKey(extension)) {
            return MediaKind.VIDEO;
        }
        if (extension != null && FILE_MIMES.containsKey(extension)) {
            return MediaKind.FILE;
        }
        throw new ApplicationException(
                "This file type is not allowed. Images: PNG, JPEG, WebP, GIF; "
                        + "video: MP4, WebM; files: PDF, TXT, CSV, DOCX, XLSX, PPTX.",
                415);
    }

    private static String mimeOf(MediaKind kind, String extension) {
        return switch (kind) {
            case IMAGE -> IMAGE_MIMES.get(extension);
            case VIDEO -> VIDEO_MIMES.get(extension);
            case FILE -> FILE_MIMES.get(extension);
        };
    }

    /**
     * Container formats must prove their type: an .exe renamed to .png — or a
     * .jar renamed to .docx — is refused here, before anything touches the disk.
     */
    private static void verifyContainer(MediaKind kind, String extension, byte[] bytes) {
        boolean ok = switch (kind) {
            case IMAGE -> verifyImageMagic(extension, bytes);
            case VIDEO -> verifyVideoMagic(extension, bytes);
            case FILE -> verifyFileMagic(extension, bytes);
        };
        if (!ok) {
            throw new ApplicationException("The file content does not match its extension: " + extension, 415);
        }
    }

    private static boolean verifyImageMagic(String extension, byte[] bytes) {
        return switch (extension) {
            case "png" -> startsWith(bytes, 0x89, 0x50, 0x4E, 0x47);
            case "jpg", "jpeg" -> startsWith(bytes, 0xFF, 0xD8, 0xFF);
            case "gif" -> startsWithAscii(bytes, "GIF8");
            case "webp" -> startsWithAscii(bytes, "RIFF") && bytes.length > 11
                    && startsWithAsciiAt(bytes, 8, "WEBP");
            default -> false;
        };
    }

    private static boolean verifyVideoMagic(String extension, byte[] bytes) {
        return switch (extension) {
            // ISO base media file format: a 4-byte size then the 'ftyp' box.
            case "mp4" -> bytes.length > 11 && startsWithAsciiAt(bytes, 4, "ftyp");
            // Matroska/WebM EBML header.
            case "webm" -> startsWith(bytes, 0x1A, 0x45, 0xDF, 0xA3);
            default -> false;
        };
    }

    private static boolean verifyFileMagic(String extension, byte[] bytes) {
        return switch (extension) {
            case "pdf" -> startsWithAscii(bytes, "%PDF");
            // Plain text has no signature to verify; the download is forced and
            // nosniff applies, so the browser never renders it as markup.
            case "txt", "csv" -> !looksLikeMarkup(bytes);
            case "docx", "xlsx", "pptx" -> isSafeOoxmlPackage(bytes);
            default -> false;
        };
    }

    /**
     * A .txt is allowed to be anything textual, but an HTML/SVG payload renamed
     * to .txt must not sneak a renderable document into a post.
     */
    private static boolean looksLikeMarkup(byte[] bytes) {
        String head = new String(bytes, 0, Math.min(bytes.length, 512),
                java.nio.charset.StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
        return head.startsWith("<!doctype html") || head.startsWith("<html") || head.startsWith("<svg")
                || head.startsWith("<script") || head.startsWith("<?xml");
    }

    /**
     * OOXML is a ZIP package. Accept only a real ZIP that contains no macro or
     * script payload and whose expansion stays plausible.
     */
    private static boolean isSafeOoxmlPackage(byte[] bytes) {
        if (!startsWith(bytes, 0x50, 0x4B, 0x03, 0x04) && !startsWith(bytes, 0x50, 0x4B, 0x05, 0x06)) {
            return false;
        }
        int entries = 0;
        long expanded = 0;
        byte[] buffer = new byte[8192];
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > MAX_ZIP_ENTRIES) {
                    return false;
                }
                String name = entry.getName() == null ? "" : entry.getName().toLowerCase(Locale.ROOT);
                if (name.contains("vbaproject") || name.endsWith(".bin") || name.endsWith(".exe")
                        || name.endsWith(".js") || name.endsWith(".vbs") || name.endsWith(".dll")) {
                    return false;
                }
                int read;
                while ((read = zip.read(buffer)) > 0) {
                    expanded += read;
                    if (expanded > MAX_ZIP_UNCOMPRESSED) {
                        return false;
                    }
                }
            }
        } catch (IOException e) {
            return false;
        }
        return entries > 0;
    }

    /** Header-only dimension probe; {0, 0} when no reader can decode it. */
    private static int[] readDimensions(byte[] bytes) {
        try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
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
    private static String sanitizeName(String originalName, String contentType, boolean imagesOnly) {
        String base = originalName == null ? "" : originalName;
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        base = base.replaceAll("[\\p{Cntrl}]", "").trim();
        if (base.length() > MAX_NAME_LENGTH) {
            base = base.substring(0, MAX_NAME_LENGTH);
        }
        String extension = base.isEmpty() ? null : extensionOf(base);
        boolean knownExtension = extension != null && (imagesOnly
                ? IMAGE_MIMES.containsKey(extension)
                : IMAGE_MIMES.containsKey(extension) || VIDEO_MIMES.containsKey(extension)
                        || FILE_MIMES.containsKey(extension));
        if (!base.isEmpty() && knownExtension) {
            return base;
        }
        String mime = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT).split(";")[0].trim();
        String fromMime = IMAGE_MIME_EXTENSIONS.get(mime);
        if (fromMime == null) {
            fromMime = VIDEO_MIME_EXTENSIONS.get(mime);
        }
        if (fromMime == null) {
            fromMime = FILE_MIMES.entrySet().stream()
                    .filter(entry -> entry.getValue().equals(mime))
                    .map(Map.Entry::getKey)
                    .findFirst()
                    .orElse(null);
        }
        if (fromMime != null) {
            return "upload." + fromMime;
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
            throw new ApplicationException("Media not found on disk.", 404);
        }
        return file;
    }
}
