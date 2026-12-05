package com.qrpublic.apartment.repository;

import com.qrpublic.apartment.entity.ProductMediaAsset;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface ProductMediaAssetRepository extends JpaRepository<ProductMediaAsset, String> {

    /**
     * Batch metadata lookup for a reference-mode read: the sale-space response
     * needs the mime type and byte count of every asset a page of pictures
     * points at, and must not pay one select per picture for it.
     */
    List<ProductMediaAsset> findByUuidIn(Collection<String> uuids);

    List<ProductMediaAsset> findByRequestUuidAndState(String requestUuid, String state);
}
