package com.qrpublic.apartment.news;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * News service: the community feed — posts by any authoring account, admin
 * guidelines pinned on top, Reddit-style up/down votes, share counts and up to
 * four attachments (image/video/file) per post laid out from their natural
 * dimensions.
 *
 * <p>
 * Scheduling is enabled here because two background loops belong to this
 * service: the moderation deadline sweep (a missed deadline deletes the post)
 * and the delivery outbox dispatcher (notification / chat / email fan-out).
 * Both are best-effort on their own schedule and neither can block a request.
 *
 * Its own deployable on purpose, mirroring comment-app: the schema
 * (news_schema), the Liquibase changelog, the upload directory and the gateway
 * namespace (/news) all belong to this module alone, so releasing news never
 * touches publiclink-app, the sole DDL owner of publiclink-db.
 *
 * Discussion is deliberately NOT stored here: comment-app already accepts the
 * POST and GUIDELINE target types, so threads plug in through its generic
 * (target_type, target_id) pair without either service gaining a cross-schema
 * dependency.
 */
@SpringBootApplication
@EnableScheduling
public class NewsApplication {

    public static void main(String[] args) {
        SpringApplication.run(NewsApplication.class, args);
    }
}
