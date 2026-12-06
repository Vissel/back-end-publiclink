package com.qrpublic.apartment.repository;

import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.Request;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface ProductRepository extends JpaRepository<Product, Long> {

    @Transactional
    @Lock(LockModeType.PESSIMISTIC_READ)
    List<Product> findProductsByRequest(Request request);

    @Transactional
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.request = :request")
    List<Product> findProductsByRequestWithWriteLock(@Param("request") Request request);

    @Transactional
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT p FROM Product p WHERE p.request.reqId IN :requestIds")
    List<Product> findProductsByRequestIds(@Param("requestIds") List<Long> requestIds);

    @Query("SELECT DISTINCT p FROM Product p " +
            "LEFT JOIN FETCH p.listPicProMap ppm " +
            "LEFT JOIN FETCH ppm.picture " +
            "WHERE p.request.reqId = :requestId")
    List<Product> findProductsWithPicturesByRequestId(@Param("requestId") Long requestId);

    /**
     * The product rows of a request WITHOUT any media, for a reference-mode sale
     * page: the gallery comes from PictureRepository.findMetadataByRequestId
     * instead, so no LONGTEXT is read. The picture collection stays lazy here and
     * must not be touched by that code path.
     */
    @Query("SELECT p FROM Product p WHERE p.request.reqId = :requestId ORDER BY p.productId")
    List<Product> findProductsForMediaReferenceRead(@Param("requestId") Long requestId);

    @Query("SELECT DISTINCT p FROM Product p LEFT JOIN FETCH p.listPicProMap WHERE p.productId = :productId")
    Optional<Product> findByIdWithPicMaps(@Param("productId") Long productId);
}
