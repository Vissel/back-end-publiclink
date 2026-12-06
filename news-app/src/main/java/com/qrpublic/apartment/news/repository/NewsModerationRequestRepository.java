package com.qrpublic.apartment.news.repository;

import com.qrpublic.apartment.news.entity.NewsModerationRequestEntity;
import org.springframework.data.domain.Pageable;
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
public interface NewsModerationRequestRepository extends JpaRepository<NewsModerationRequestEntity, Long> {

        Optional<NewsModerationRequestEntity> findByUuid(String uuid);

        /** The post's single open request, if any. */
        Optional<NewsModerationRequestEntity> findByPostIdAndStatus(Long postId, String status);

        /** The open request of each post on one feed page, in one query. */
        List<NewsModerationRequestEntity> findByPostIdInAndStatus(List<Long> postIds, String status);

        /** Retry replay: the same caller and key must return the original request. */
        Optional<NewsModerationRequestEntity> findByRequestedByAndIdempotencyKey(String requestedBy,
                        String idempotencyKey);

        /**
         * Deadline candidates for the worker. Ordered by the decision instant so a
         * backlog drains in the order the deadlines were missed; id keeps the scan
         * stable when two requests share a millisecond.
         */
        @Query("SELECT r FROM NewsModerationRequestEntity r "
                        + "WHERE r.status = 'PENDING' AND r.deadlineAt <= :now "
                        + "ORDER BY r.deadlineAt ASC, r.id ASC")
        List<NewsModerationRequestEntity> findDue(@Param("now") Timestamp now, Pageable pageable);

        /** Every request of one post, newest first (management detail + audit). */
        List<NewsModerationRequestEntity> findByPostIdOrderByCreatedAtDescIdDesc(Long postId);

        /** The poster's pending inbox, soonest deadline first. */
        @Query("SELECT r FROM NewsModerationRequestEntity r, NewsPostEntity p "
                        + "WHERE r.postId = p.id AND p.authorUsername = :author AND r.status = 'PENDING' "
                        + "ORDER BY r.deadlineAt ASC, r.id ASC")
        List<NewsModerationRequestEntity> findPendingForAuthor(@Param("author") String author, Pageable pageable);

        @Query("SELECT COUNT(r) FROM NewsModerationRequestEntity r, NewsPostEntity p "
                        + "WHERE r.postId = p.id AND p.authorUsername = :author AND r.status = 'PENDING'")
        long countPendingForAuthor(@Param("author") String author);

        /**
         * Admin log with optional filters; empty string means "any". Strings rather
         * than nullable booleans keep Hibernate 6 out of untyped-null predicate
         * territory.
         */
        @Query("SELECT r FROM NewsModerationRequestEntity r "
                        + "WHERE (:statusFilter = '' OR r.status = :statusFilter) "
                        + "AND (:actionFilter = '' OR r.action = :actionFilter) "
                        + "ORDER BY r.createdAt DESC, r.id DESC")
        List<NewsModerationRequestEntity> findAdminPage(@Param("statusFilter") String statusFilter,
                        @Param("actionFilter") String actionFilter, Pageable pageable);

        @Query("SELECT COUNT(r) FROM NewsModerationRequestEntity r "
                        + "WHERE (:statusFilter = '' OR r.status = :statusFilter) "
                        + "AND (:actionFilter = '' OR r.action = :actionFilter)")
        long countAdminPage(@Param("statusFilter") String statusFilter,
                        @Param("actionFilter") String actionFilter);

        /**
         * Releases the pending slot of one request. The supplied status must match
         * PENDING so a second actor (poster edit racing the deadline worker) cannot
         * overwrite an outcome that already happened.
         */
        @Transactional
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE NewsModerationRequestEntity r SET r.status = :status, r.pendingKey = NULL, "
                        + "r.completedBy = :completedBy, r.completedActorKind = :actorKind, "
                        + "r.completedAt = :now, r.completionNote = :note, r.executedAt = :executedAt "
                        + "WHERE r.id = :id AND r.status = 'PENDING'")
        int close(@Param("id") Long id, @Param("status") String status,
                        @Param("completedBy") String completedBy, @Param("actorKind") String actorKind,
                        @Param("now") Timestamp now, @Param("note") String note,
                        @Param("executedAt") Timestamp executedAt);
}
