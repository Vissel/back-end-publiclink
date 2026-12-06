package com.qrpublic.apartment.news.repository;

import com.qrpublic.apartment.news.entity.NewsOutboxEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;

@Repository
public interface NewsOutboxRepository extends JpaRepository<NewsOutboxEntity, Long> {

        /**
         * Rows this dispatcher may take: due, still pending, and either unleased or
         * with an expired lease (so a crashed instance's rows are recoverable).
         */
        @Query("SELECT o FROM NewsOutboxEntity o "
                        + "WHERE o.status = 'PENDING' AND o.nextAttemptAt <= :now "
                        + "AND (o.leaseUntil IS NULL OR o.leaseUntil < :now) "
                        + "ORDER BY o.nextAttemptAt ASC, o.id ASC")
        List<NewsOutboxEntity> findDue(@Param("now") Timestamp now, Pageable pageable);

        @Transactional
        @Modifying(clearAutomatically = true)
        @Query("UPDATE NewsOutboxEntity o SET o.leaseUntil = :leaseUntil, o.updatedAt = :now "
                        + "WHERE o.id = :id AND (o.leaseUntil IS NULL OR o.leaseUntil < :now)")
        int lease(@Param("id") Long id, @Param("leaseUntil") Timestamp leaseUntil, @Param("now") Timestamp now);
}
