package com.qrpublic.apartment.news.repository;

import com.qrpublic.apartment.news.entity.NewsPostEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

@Repository
public interface NewsPostRepository extends JpaRepository<NewsPostEntity, Long> {

        Optional<NewsPostEntity> findByUuid(String uuid);

        /** Newest-first NEWS page one: deleted rows never appear in a feed. */
        @Query("SELECT p FROM NewsPostEntity p WHERE p.postType = 'NEWS' AND p.deleted = false "
                        + "ORDER BY p.createdAt DESC, p.id DESC")
        List<NewsPostEntity> findFirstPageNew(Pageable pageable);

        /**
         * Newest-first NEWS page after the first. Keyset paging on
         * (createdAt, id) so a page never splits on concurrent inserts.
         */
        @Query("SELECT p FROM NewsPostEntity p WHERE p.postType = 'NEWS' AND p.deleted = false "
                        + "AND (p.createdAt < :cursorTime OR (p.createdAt = :cursorTime AND p.id < :cursorId)) "
                        + "ORDER BY p.createdAt DESC, p.id DESC")
        List<NewsPostEntity> findNextPageNew(@Param("cursorTime") Timestamp cursorTime,
                        @Param("cursorId") Long cursorId,
                        Pageable pageable);

        /**
         * Highest-score-first NEWS page one; score is maintained by the vote domain.
         */
        @Query("SELECT p FROM NewsPostEntity p WHERE p.postType = 'NEWS' AND p.deleted = false "
                        + "ORDER BY p.score DESC, p.id DESC")
        List<NewsPostEntity> findFirstPageTop(Pageable pageable);

        /** Top-sorted continuation; keyset on (score, id). */
        @Query("SELECT p FROM NewsPostEntity p WHERE p.postType = 'NEWS' AND p.deleted = false "
                        + "AND (p.score < :cursorScore OR (p.score = :cursorScore AND p.id < :cursorId)) "
                        + "ORDER BY p.score DESC, p.id DESC")
        List<NewsPostEntity> findNextPageTop(@Param("cursorScore") int cursorScore,
                        @Param("cursorId") Long cursorId,
                        Pageable pageable);

        /** The pinned band: live guidelines, newest first, bounded by the page. */
        @Query("SELECT p FROM NewsPostEntity p WHERE p.postType = 'GUIDELINE' AND p.deleted = false "
                        + "ORDER BY p.createdAt DESC, p.id DESC")
        List<NewsPostEntity> findGuidelines(Pageable pageable);

        /**
         * The vote delta move: one statement so the tallies and the vote row
         * commit together. flushAutomatically matters — the pending vote
         * insert/delete must reach the DB before anything re-reads the post, and
         * clearAutomatically drops the stale entity the counts were read from.
         */
        @Transactional
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE NewsPostEntity p SET p.upCount = p.upCount + :dUp, "
                        + "p.downCount = p.downCount + :dDown, p.score = p.score + :dScore "
                        + "WHERE p.id = :postId")
        int applyVoteDeltas(@Param("postId") Long postId,
                        @Param("dUp") int dUp,
                        @Param("dDown") int dDown,
                        @Param("dScore") int dScore);

        /** Share counter bump; same flush/clear reasoning as the vote delta. */
        @Transactional
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE NewsPostEntity p SET p.shareCount = p.shareCount + 1 WHERE p.id = :postId")
        int incrementShare(@Param("postId") Long postId);

        // ------------------------------------------------------------ paging

        /** Total live NEWS rows; the real denominator of the numbered pager. */
        @Query("SELECT COUNT(p) FROM NewsPostEntity p WHERE p.postType = 'NEWS' AND p.deleted = false")
        long countLiveNews();

        // ------------------------------------------------------ row locking

        /**
         * Locks one post for the duration of the mutation transaction. Every
         * content/lifecycle write path takes this lock FIRST, before touching a
         * moderation request, so delete/restore/edit and the deadline worker can
         * never interleave on the same post.
         */
        @Transactional
        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("SELECT p FROM NewsPostEntity p WHERE p.id = :id")
        Optional<NewsPostEntity> lockById(@Param("id") Long id);

        // -------------------------------------------------- guarded changes

        /**
         * Content edit guarded by the version the caller was shown. A no-op save
         * (same title/body, same media) never reaches this method, so it cannot
         * bump content_revision and therefore cannot fulfil a moderation ask.
         */
        @Transactional
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE NewsPostEntity p SET p.title = :title, p.body = :body, "
                        + "p.editedAt = :now, p.lastEditedBy = :actor, "
                        + "p.version = p.version + 1, p.contentRevision = p.contentRevision + 1 "
                        + "WHERE p.id = :postId AND p.version = :expectedVersion AND p.deleted = false")
        int updateContent(@Param("postId") Long postId,
                        @Param("title") String title,
                        @Param("body") String body,
                        @Param("actor") String actor,
                        @Param("now") Timestamp now,
                        @Param("expectedVersion") long expectedVersion);

        /**
         * Soft delete with the full deletion story. Content and media are kept
         * (the old implementation erased the body) so the post can be restored
         * inside the 24 hour window and so its direct link can explain itself.
         */
        @Transactional
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE NewsPostEntity p SET p.deleted = true, p.deletedAt = :now, "
                        + "p.deletedBy = :actor, p.deletedActorKind = :actorKind, "
                        + "p.deletionReason = :reason, p.deletionReasonCode = :reasonCode, "
                        + "p.deletionGeneration = p.deletionGeneration + 1, p.version = p.version + 1 "
                        + "WHERE p.id = :postId AND p.deleted = false AND p.version = :expectedVersion")
        int markDeleted(@Param("postId") Long postId,
                        @Param("actor") String actor,
                        @Param("actorKind") String actorKind,
                        @Param("reason") String reason,
                        @Param("reasonCode") String reasonCode,
                        @Param("now") Timestamp now,
                        @Param("expectedVersion") long expectedVersion);

        /**
         * Undo a soft delete. The deletion generation is part of the guard so a
         * restore queued against an older deletion can never resurrect a row that
         * was deleted again in the meantime.
         */
        @Transactional
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE NewsPostEntity p SET p.deleted = false, p.deletedAt = NULL, p.deletedBy = NULL, "
                        + "p.deletedActorKind = NULL, p.deletionReason = NULL, p.deletionReasonCode = NULL, "
                        + "p.version = p.version + 1 "
                        + "WHERE p.id = :postId AND p.deleted = true "
                        + "AND p.deletionGeneration = :generation AND p.version = :expectedVersion")
        int restore(@Param("postId") Long postId,
                        @Param("generation") int generation,
                        @Param("expectedVersion") long expectedVersion);

        // ----------------------------------------------------- admin listing

        /**
         * Management listing with optional type/author/deleted filters; empty
         * strings mean "any". Kept as strings because comparing a nullable
         * boolean parameter is exactly where Hibernate 6 gets untyped.
         */
        @Query("SELECT p FROM NewsPostEntity p "
                        + "WHERE (:typeFilter = '' OR p.postType = :typeFilter) "
                        + "AND (:authorFilter = '' OR p.authorUsername = :authorFilter) "
                        + "AND (:deletedFilter = 'ALL' "
                        + "     OR (:deletedFilter = 'DELETED' AND p.deleted = true) "
                        + "     OR (:deletedFilter = 'LIVE' AND p.deleted = false)) "
                        + "ORDER BY p.createdAt DESC, p.id DESC")
        List<NewsPostEntity> findAdminPage(@Param("typeFilter") String typeFilter,
                        @Param("authorFilter") String authorFilter,
                        @Param("deletedFilter") String deletedFilter,
                        Pageable pageable);

        @Query("SELECT COUNT(p) FROM NewsPostEntity p "
                        + "WHERE (:typeFilter = '' OR p.postType = :typeFilter) "
                        + "AND (:authorFilter = '' OR p.authorUsername = :authorFilter) "
                        + "AND (:deletedFilter = 'ALL' "
                        + "     OR (:deletedFilter = 'DELETED' AND p.deleted = true) "
                        + "     OR (:deletedFilter = 'LIVE' AND p.deleted = false))")
        long countAdminPage(@Param("typeFilter") String typeFilter,
                        @Param("authorFilter") String authorFilter,
                        @Param("deletedFilter") String deletedFilter);
}
