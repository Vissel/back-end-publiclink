package com.qrpublic.apartment.comment.repository;

import com.qrpublic.apartment.comment.entity.CommentModerationEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CommentModerationEventRepository
        extends JpaRepository<CommentModerationEventEntity, Long> {

    List<CommentModerationEventEntity> findByCommentIdOrderByOccurredAtDescIdDesc(Long commentId);
}
