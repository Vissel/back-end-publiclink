package com.qrpublic.apartment.news;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * News service: the community feed — posts by any logged-in user, admin
 * guidelines pinned on top, Reddit-style up/down votes, share counts and up
 * to four images per post laid out from their natural dimensions.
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
public class NewsApplication {

    public static void main(String[] args) {
        SpringApplication.run(NewsApplication.class, args);
    }
}
