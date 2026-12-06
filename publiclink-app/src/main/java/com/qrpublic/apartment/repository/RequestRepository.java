package com.qrpublic.apartment.repository;

import com.qrpublic.apartment.entity.Request;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

public interface RequestRepository extends JpaRepository<Request, Long> {

    @Transactional
    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<Request> findByReqUUID(String uuid);

    /**
     * Unlocked read for paths that only inspect the request, such as the media
     * upload's ownership check. {@link #findByReqUUID(String)} carries a
     * pessimistic read lock, which Hibernate refuses outside a transaction, so a
     * lock-free reader is the correct tool for a request thread that opens none.
     */
    @Query("SELECT r FROM Request r WHERE r.reqUUID = :uuid")
    Optional<Request> findRequestForRead(@Param("uuid") String uuid);

    @Transactional
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Request r where r.id = :id")
    Optional<Request> findByIdForUpdate(Long id);
}
