package com.qrpublic.apartment.news.repository;

import com.qrpublic.apartment.news.entity.NewsVoteEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface NewsVoteRepository extends JpaRepository<NewsVoteEntity, Long> {

    Optional<NewsVoteEntity> findByPostIdAndUsername(Long postId, String username);

    /** The viewer's votes for a whole feed page in one query. */
    List<NewsVoteEntity> findByUsernameAndPostIdIn(String username, List<Long> postIds);
}
