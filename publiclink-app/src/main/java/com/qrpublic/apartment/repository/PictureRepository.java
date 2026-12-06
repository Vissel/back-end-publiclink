package com.qrpublic.apartment.repository;

import com.qrpublic.apartment.entity.Picture;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface PictureRepository extends JpaRepository<Picture, Long> {

    /**
     * Metadata of every picture attached to a request's products, in gallery
     * order and WITHOUT {@code picture.data}.
     * <p>
     * This is what makes a reference-mode read cheap: the plain
     * {@code findProductsWithPicturesByRequestId} fetch has to page each
     * LONGTEXT into memory even when the response is going to carry URLs only,
     * and hiding the column during JSON serialization would not change that.
     * Columns: productId, picId, title, mediaType, assetId.
     */
    @Query("SELECT p.productId, pic.picId, pic.title, pic.mediaType, pic.assetId "
            + "FROM ProductPictureMap ppm JOIN ppm.picture pic JOIN ppm.product p JOIN p.request r "
            + "WHERE r.reqId = :requestId ORDER BY p.productId, ppm.map_id")
    List<Object[]> findMetadataByRequestId(@Param("requestId") Long requestId);

    /**
     * Rows the media backfill still has to copy to disk: inline bytes and no
     * asset reference yet. Ordered by primary key so an operator can resume
     * simply by re-running - processed rows stop matching this predicate, and
     * {@code afterId} lets a run be split without rescanning.
     * <p>
     * Columns: picId, mediaType, data, requestUuid (the owning product's
     * request, which is what the asset's ownership check is stamped with).
     */
    @Query("SELECT pic.picId, pic.mediaType, pic.data, r.reqUUID "
            + "FROM ProductPictureMap ppm JOIN ppm.picture pic JOIN ppm.product p JOIN p.request r "
            + "WHERE pic.assetId IS NULL AND pic.data IS NOT NULL AND pic.data <> '' "
            + "AND pic.picId > :afterId ORDER BY pic.picId")
    List<Object[]> findPendingMigrationRows(@Param("afterId") Long afterId, Pageable pageable);

    /** True when a picture already points at a media asset. */
    @Query("SELECT COUNT(pic) FROM Picture pic WHERE pic.assetId IS NOT NULL")
    long countMigrated();

    /**
     * Points one picture at a stored asset without loading the row, which is how
     * the backfill attaches media without dragging every {@code data} LONGTEXT
     * through the persistence context on its way to updating it. {@code data} is
     * deliberately left in place as the legacy copy.
     * <p>
     * Requires a transaction; {@code ProductMediaBackfill} opens one per row.
     * The flush is what keeps the asset that was just saved in the same
     * transaction from being discarded by the clear, and the clear is what keeps a
     * long session honest: a bulk update never touches an already-loaded
     * {@code Picture}, so without it a row read earlier in the same persistence
     * context would still report no asset.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Picture pic SET pic.assetId = :assetId WHERE pic.picId = :picId")
    int attachAsset(@Param("picId") Long picId, @Param("assetId") String assetId);
}
