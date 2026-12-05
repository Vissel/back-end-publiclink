package com.qrpublic.apartment.news.core.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;

/**
 * The authoritative "now" of every deadline decision.
 *
 * <p>
 * The value comes from the DATABASE, not from the application's wall clock.
 * Deadlines are compared against stored timestamps written by this service, so
 * two hosts with slightly different clock drift — or one host whose clock was
 * adjusted after a request was created — must not disagree about whether a
 * deadline passed. Asking the database removes that whole class of argument.
 *
 * <p>
 * A database that cannot answer (a connection blip while a worker tick is
 * running) falls back to the JVM clock and logs it: refusing to act at all
 * would silently suspend moderation, which is worse than a bounded skew.
 *
 * <p>
 * Tests replace the bean (or its {@code now()} via a fixed subclass) instead
 * of sleeping, so boundary behaviour at exactly 12h / 24h / deadline is
 * deterministic.
 */
@Slf4j
@Service
public class NewsClock {

    @PersistenceContext
    private EntityManager entityManager;

    /** Current database instant, millisecond precision. */
    public Timestamp now() {
        try {
            Object value = entityManager
                    .createNativeQuery("SELECT CURRENT_TIMESTAMP(3)")
                    .getSingleResult();
            if (value instanceof Timestamp timestamp) {
                return timestamp;
            }
            if (value instanceof java.time.LocalDateTime local) {
                return Timestamp.valueOf(local);
            }
            if (value instanceof java.time.OffsetDateTime offset) {
                return Timestamp.from(offset.toInstant());
            }
        } catch (RuntimeException e) {
            log.warn("Database clock unavailable ({}); using the JVM clock for this decision",
                    e.getMessage());
        }
        return new Timestamp(System.currentTimeMillis());
    }

    public long nowMillis() {
        return now().getTime();
    }
}
