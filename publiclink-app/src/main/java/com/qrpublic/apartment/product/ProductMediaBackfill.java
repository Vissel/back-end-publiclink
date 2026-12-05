package com.qrpublic.apartment.product;

import com.qrpublic.apartment.entity.ProductMediaAsset;
import com.qrpublic.apartment.repository.PictureRepository;
import com.qrpublic.apartment.repository.ProductMediaAssetRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Copies the bytes that are still inside {@code picture.data} onto the disk, so
 * an existing sale page stops paying for a LONGTEXT on every view.
 * <p>
 * This is an operator tool, not a startup task. It only runs when
 * {@code --backfill-product-media} is on the command line, because a normal
 * start that silently rewrote rows would make an unnoticed disk problem (a
 * read-only mount, a full volume) a silent data-loss event, and because the
 * process is meant to exit when the pass is over rather than serve traffic with
 * half a table moved.
 * <p>
 * The move is strictly additive: {@code data} is never cleared, so every row
 * stays readable from the database if its file goes missing, and the whole run
 * can be undone by ignoring {@code asset_id}. Rows are walked by primary key,
 * so
 * re-running simply continues - a row that gained an {@code assetId} no longer
 * matches the pending predicate. Anything the run cannot trust is left inline
 * and counted, never deleted: unreadable base64, a head that matches no
 * supported format, or bytes over the size a seller could upload today.
 */
@Slf4j
@Component
public class ProductMediaBackfill {

    /** Command-line switch an operator must pass for any work to happen. */
    public static final String ARG_FLAG = "--backfill-product-media";
    private static final String ARG_BATCH = "--backfill-batch-size=";
    private static final String ARG_MAX_ROWS = "--backfill-max-rows=";
    private static final String ARG_DRY_RUN = "--backfill-dry-run";

    private static final int DEFAULT_BATCH_SIZE = 200;
    /** Safety net so a mis-pointed run cannot walk the whole table by accident. */
    private static final int DEFAULT_MAX_ROWS = 100_000;
    private static final int MIN_BATCH_SIZE = 1;
    private static final int MAX_BATCH_SIZE = 2_000;

    @Autowired
    private PictureRepository pictureRepository;

    @Autowired
    private ProductMediaAssetRepository assetRepository;

    @Autowired
    private ProductMediaStore store;

    @Autowired
    private ProductMediaPolicy policy;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /**
     * Runs one pass. Each row is committed on its own, so a single bad row is
     * counted and skipped instead of rolling back everything already copied.
     */
    public Summary run(Options options) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        // Same bytes for the same request are stored once: a seller who puts the
        // same logo on twenty products would otherwise get twenty copies.
        Map<String, String> byDigest = new HashMap<>();
        long afterId = 0L;
        int migrated = 0;
        int skipped = 0;
        int remaining = options.maxRows();

        while (remaining > 0) {
            List<Object[]> rows = pictureRepository.findPendingMigrationRows(
                    afterId, PageRequest.of(0, options.batchSize()));
            if (rows.isEmpty()) {
                break;
            }
            for (Object[] row : rows) {
                long picId = ((Number) row[0]).longValue();
                // The cursor moves whether or not this row succeeds, otherwise a
                // row the run cannot handle would make the pass loop forever.
                afterId = picId;
                remaining--;
                boolean moved;
                try {
                    moved = migrateOne(row, picId, byDigest, transaction, options.dryRun());
                } catch (RuntimeException e) {
                    // One unusable row must not abort a pass over a whole table:
                    // it stays inline and is reported instead.
                    log.warn("Product media backfill could not migrate picture {}", picId, e);
                    moved = false;
                }
                if (moved) {
                    migrated++;
                } else {
                    skipped++;
                }
            }
            log.info("Product media backfill progress: {} migrated, {} skipped, cursor at picId {}",
                    migrated, skipped, afterId);
        }
        Summary summary = new Summary(migrated, skipped, afterId, options.dryRun());
        log.info("Product media backfill {}: {} migrated, {} skipped, stopped at picId {}",
                summary.dryRun() ? "dry run" : "run", summary.migrated(), summary.skipped(), summary.lastId());
        return summary;
    }

    /** @return true when the row now points at a stored file */
    private boolean migrateOne(Object[] row, long picId, Map<String, String> byDigest,
            TransactionTemplate transaction, boolean dryRun) {
        String mediaType = (String) row[1];
        String data = (String) row[2];
        String requestUuid = (String) row[3];

        byte[] bytes = decode(data);
        if (bytes == null) {
            log.warn("Skipping picture {}: stored data is not readable base64.", picId);
            return false;
        }
        String mimeType = ProductMediaPolicy.mimeTypeOf(headOf(bytes));
        if (mimeType == null) {
            log.warn("Skipping picture {}: stored bytes are not a supported image or video.", picId);
            return false;
        }
        String kind = ProductMediaValidator.VIDEO.equals(mediaType)
                || mimeType.startsWith("video/") ? ProductMediaValidator.VIDEO : ProductMediaValidator.IMAGE;
        // A legacy row that predates the size limits can be bigger than what is
        // allowed now. Leaving it inline is correct: readers fall back to the
        // stored bytes, and the file would otherwise break the rule on download.
        if (bytes.length > policy.maxBytesFor(kind)) {
            log.warn("Skipping picture {}: {} bytes exceeds the current {} limit.",
                    picId, bytes.length, ProductMediaPolicy.humanLimit(policy.maxBytesFor(kind)));
            return false;
        }
        if (dryRun) {
            return true;
        }

        String digest = ProductMediaStore.sha256(bytes);
        String sharedKey = requestUuid + "|" + digest;
        String alreadyStored = byDigest.get(sharedKey);
        if (alreadyStored != null) {
            transaction.executeWithoutResult(status -> attach(picId, alreadyStored));
            return true;
        }

        String assetUuid = UUID.randomUUID().toString();
        ProductMediaStore.Stored stored = store.write(bytes, extensionOf(kind, mimeType));
        transaction.executeWithoutResult(status -> {
            assetRepository.save(newAsset(assetUuid, requestUuid, stored.storageKey(), kind, mimeType,
                    bytes.length, digest));
            attach(picId, assetUuid);
        });
        byDigest.put(sharedKey, assetUuid);
        return true;
    }

    /**
     * An asset moved off the database is {@code BOUND} immediately, because the
     * picture is attached in the same transaction: there is no window in which
     * the file exists unclaimed, and none in which a row points at nothing.
     */
    private static ProductMediaAsset newAsset(String uuid, String requestUuid, String storageKey,
            String mediaType, String mimeType, long sizeBytes, String sha256) {
        Timestamp now = new Timestamp(System.currentTimeMillis());
        ProductMediaAsset asset = new ProductMediaAsset();
        asset.setUuid(uuid);
        asset.setRequestUuid(requestUuid);
        // No owner username: the bytes came out of the database, where whoever
        // uploaded them was never recorded, and ownership only gates uploads.
        asset.setStorageKey(storageKey);
        asset.setMediaType(mediaType);
        asset.setMimeType(mimeType);
        asset.setSizeBytes(sizeBytes);
        asset.setSha256(sha256);
        asset.setState(ProductMediaAsset.STATE_BOUND);
        asset.setCreatedAt(now);
        asset.setBoundAt(now);
        return asset;
    }

    private void attach(long picId, String assetUuid) {
        if (pictureRepository.attachAsset(picId, assetUuid) != 1) {
            throw new IllegalStateException("Picture " + picId + " vanished during migration");
        }
    }

    /** Data URI header is optional on legacy rows; the MIME lives in the bytes. */
    private static byte[] decode(String data) {
        if (data == null || data.isBlank()) {
            return null;
        }
        String payload = data.trim();
        if (payload.regionMatches(true, 0, "data:", 0, 5)) {
            int comma = payload.indexOf(',');
            if (comma < 0) {
                return null;
            }
            payload = payload.substring(comma + 1);
        }
        try {
            // MIME decoder tolerates the line wrapping older writers produced;
            // the signature check afterwards is what rejects genuinely wrong bytes.
            return Base64.getMimeDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] headOf(byte[] bytes) {
        int length = Math.min(bytes.length, ProductMediaPolicy.SNIFF_BYTES);
        byte[] head = new byte[length];
        System.arraycopy(bytes, 0, head, 0, length);
        return head;
    }

    private static String extensionOf(String mediaType, String mimeType) {
        String subtype = mimeType.substring(mimeType.indexOf('/') + 1).toLowerCase(Locale.ROOT);
        return "jpeg".equals(subtype) ? "jpg" : subtype;
    }

    /** Command-line parsing, kept here so {@code main} stays two lines. */
    public static Options optionsFrom(String[] args) {
        int batchSize = DEFAULT_BATCH_SIZE;
        int maxRows = DEFAULT_MAX_ROWS;
        boolean dryRun = false;
        for (String arg : args) {
            if (arg.startsWith(ARG_BATCH)) {
                batchSize = Integer.parseInt(arg.substring(ARG_BATCH.length()));
            } else if (arg.startsWith(ARG_MAX_ROWS)) {
                maxRows = Integer.parseInt(arg.substring(ARG_MAX_ROWS.length()));
            } else if (ARG_DRY_RUN.equals(arg)) {
                dryRun = true;
            }
        }
        if (batchSize < MIN_BATCH_SIZE || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(ARG_BATCH + " must be between "
                    + MIN_BATCH_SIZE + " and " + MAX_BATCH_SIZE);
        }
        if (maxRows < 1) {
            throw new IllegalArgumentException(ARG_MAX_ROWS + " must be at least 1");
        }
        return new Options(batchSize, maxRows, dryRun);
    }

    public static boolean isRequested(String[] args) {
        for (String arg : args) {
            if (ARG_FLAG.equals(arg)) {
                return true;
            }
        }
        return false;
    }

    /** How much of the table one invocation may touch. */
    public record Options(int batchSize, int maxRows, boolean dryRun) {
    }

    /** What a pass did, for the operator and the exit code. */
    public record Summary(int migrated, int skipped, long lastId, boolean dryRun) {
    }
}
