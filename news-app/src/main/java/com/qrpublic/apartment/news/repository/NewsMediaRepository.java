package com.qrpublic.apartment.news.repository;

import com.qrpublic.apartment.news.entity.NewsMediaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

@Repository
public interface NewsMediaRepository extends JpaRepository<NewsMediaEntity, Long> {

        Optional<NewsMediaEntity> findByUuid(String uuid);

        /** A page of posts' active attachments in one query, ordinal order kept. */
        List<NewsMediaEntity> findByPostIdInAndActiveTrueOrderByPostIdAscOrdinalAsc(List<Long> postIds);

        List<NewsMediaEntity> findByPostIdAndActiveTrueOrderByOrdinalAsc(Long postId);

        /** Every row of a post, detached ones included (restore/audit views). */
        List<NewsMediaEntity> findByPostIdOrderByOrdinalAsc(Long postId);

        long countByPostIdAndActiveTrue(Long postId);

        /**
         * Detaches one attachment. Detaching, not deleting, keeps the bytes and the
         * row so an admin restore within the window brings the post back intact.
         */
        @Transactional
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE NewsMediaEntity m SET m.active = false, m.detachedAt = :now "
                        + "WHERE m.postId = :postId AND m.uuid = :uuid AND m.active = true")
        int detach(@Param("postId") Long postId, @Param("uuid") String uuid, @Param("now") Timestamp now);

        /** Rewrites the display order of one still-active attachment. */
        @Transactional
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE NewsMediaEntity m SET m.ordinal = :ordinal "
                        + "WHERE m.postId = :postId AND m.uuid = :uuid AND m.active = true")
        int reorder(@Param("postId") Long postId, @Param("uuid") String uuid, @Param("ordinal") int ordinal);
}
