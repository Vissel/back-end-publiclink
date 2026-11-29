package com.qrpublic.apartment.news.repository;

import com.qrpublic.apartment.news.entity.NewsImageEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface NewsImageRepository extends JpaRepository<NewsImageEntity, Long> {

    Optional<NewsImageEntity> findByUuid(String uuid);

    /** A page of posts' images in one query, ordinal order preserved. */
    List<NewsImageEntity> findByPostIdInOrderByPostIdAscOrdinalAsc(List<Long> postIds);
}
