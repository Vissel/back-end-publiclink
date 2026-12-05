package com.qrpublic.apartment.product;

import com.qrpublic.apartment.exception.ApplicationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/**
 * The disk half of product media: where the bytes go, and how they come back.
 * <p>
 * Two invariants make this safe to expose through a download endpoint. Every
 * name is generated here ({@link UUID} plus an extension the policy derived
 * from
 * the verified bytes), so a hostile upload name can never steer a path. And
 * every
 * read re-derives the location from the configured root and refuses a resolved
 * path that escaped it, so a corrupted storage key cannot turn the endpoint
 * into
 * an arbitrary file reader.
 * <p>
 * A finalized file is written to a sibling {@code .part} name and moved into
 * place atomically: a request must never be able to serve a half-written image,
 * which a plain {@code Files.write} under the final name would allow.
 */
@Slf4j
@Component
public class ProductMediaStore {

    private static final String TEMP_SUFFIX = ".part";

    @Autowired
    private ProductMediaPolicy policy;

    /** Upload directory root, created on demand. */
    public Path root() {
        String configured = policy.getConfiguredUploadDir();
        String base = configured == null || configured.isBlank()
                ? System.getProperty("java.io.tmpdir") + "/publiclink-product-uploads"
                : configured.trim();
        Path dir = Paths.get(base).toAbsolutePath().normalize();
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            log.error("Product media directory is not creatable: {}", dir, e);
            throw new ApplicationException("Product media storage is not writable.", 500);
        }
        return dir;
    }

    /**
     * Writes the bytes under a freshly generated key and returns that key with
     * the SHA-256 of what was stored.
     */
    public Stored write(byte[] bytes, String extension) {
        String storageKey = UUID.randomUUID() + "." + extension;
        Path dir = root();
        Path temp = dir.resolve(UUID.randomUUID() + TEMP_SUFFIX);
        Path target = dir.resolve(storageKey);
        try {
            Files.write(temp, bytes);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.error("Unable to store product media {}", storageKey, e);
            deleteQuietly(temp);
            throw new ApplicationException("Unable to store the uploaded file.", 500);
        }
        return new Stored(storageKey, sha256(bytes));
    }

    /**
     * Location of a stored file for reading. A missing file is a 404 rather than
     * a 500: the row may predate a lost disk (a temp-directory reboot), and the
     * caller falls back to the inline bytes when it still has them.
     */
    public Path resolveForRead(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new ApplicationException("Media file not found.", 404);
        }
        Path dir = root();
        Path file = dir.resolve(storageKey).normalize();
        if (!file.startsWith(dir) || !Files.isRegularFile(file)) {
            throw new ApplicationException("Media file not found.", 404);
        }
        return file;
    }

    public boolean exists(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            return false;
        }
        Path dir = root();
        Path file = dir.resolve(storageKey).normalize();
        return file.startsWith(dir) && Files.isRegularFile(file);
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            // Every JDK ships SHA-256; failing here means the platform is broken.
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("Could not remove temporary product media file {}", path, e);
        }
    }

    /** Generated storage key plus the checksum of the stored bytes. */
    public record Stored(String storageKey, String sha256) {
    }
}
