package com.qrpublic.apartment.news.repository;

import com.qrpublic.apartment.news.entity.NewsPostEventEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NewsPostEventRepository extends JpaRepository<NewsPostEventEntity, Long> {

    /** One post's audit trail, newest first. */
    List<NewsPostEventEntity> findByPostIdOrderByOccurredAtDescIdDesc(Long postId, Pageable pageable);

    long countByPostId(Long postId);
}
