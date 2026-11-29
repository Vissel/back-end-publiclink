package com.qrpublic.apartment.news.repository;

import com.qrpublic.apartment.news.entity.NewsPostEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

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
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE NewsPostEntity p SET p.upCount = p.upCount + :dUp, "
                        + "p.downCount = p.downCount + :dDown, p.score = p.score + :dScore "
                        + "WHERE p.id = :postId")
        int applyVoteDeltas(@Param("postId") Long postId,
                        @Param("dUp") int dUp,
                        @Param("dDown") int dDown,
                        @Param("dScore") int dScore);

        /** Share counter bump; same flush/clear reasoning as the vote delta. */
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query("UPDATE NewsPostEntity p SET p.shareCount = p.shareCount + 1 WHERE p.id = :postId")
        int incrementShare(@Param("postId") Long postId);
}
