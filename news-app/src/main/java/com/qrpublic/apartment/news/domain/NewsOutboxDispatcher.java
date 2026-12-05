package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.core.service.CoreNewsService;
import com.qrpublic.apartment.news.core.service.NewsClock;
import com.qrpublic.apartment.news.entity.NewsOutboxEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;

/**
 * The delivery loop for moderation notifications.
 *
 * <p>
 * Each tick leases a bounded batch of due outbox rows and attempts delivery.
 * The lease (rather than a plain "pick up") is what makes this safe to run on
 * more than one instance: two workers may scan the same row, but only one of
 * them can own it, and a worker that dies mid-delivery leaves a lease that
 * expires so the row comes back instead of being lost.
 *
 * <p>
 * Retries back off exponentially from 30 seconds, capped at 30 minutes; after
 * ten failed attempts the row is parked as FAILED for an operator to see. No
 * failure here can block the deadline worker or the other channels, and a
 * delivery failure never suspends enforcement.
 */
@Slf4j
@Component
public class NewsOutboxDispatcher {

    private static final long BASE_BACKOFF_MS = 30_000L;
    private static final long MAX_BACKOFF_MS = 30L * 60 * 1000;
    private static final int MAX_ATTEMPTS = 10;

    @Autowired
    private CoreNewsService coreNewsService;

    @Autowired
    private NewsDeliveryClient deliveryClient;

    @Autowired
    private NewsClock clock;

    @Value("${news.outbox.batch-size:50}")
    private int batchSize;

    @Value("${news.outbox.lease-ms:300000}")
    private long leaseMs;

    @Scheduled(fixedDelayString = "${news.outbox.scan-ms:30000}", initialDelayString = "${news.outbox.initial-delay-ms:15000}")
    public void dispatch() {
        List<NewsOutboxEntity> due;
        try {
            due = coreNewsService.findDueOutbox(batchSize);
        } catch (RuntimeException e) {
            log.warn("Unable to read due outbox rows: {}", e.getMessage());
            return;
        }
        if (due.isEmpty()) {
            return;
        }
        Timestamp now = clock.now();
        for (NewsOutboxEntity row : due) {
            try {
                if (!coreNewsService.leaseOutbox(row.getId(), new Timestamp(now.getTime() + leaseMs))) {
                    continue;
                }
                dispatchOne(row);
            } catch (RuntimeException e) {
                // Leave the row leased until it expires; the next tick retries.
                log.error("Unable to dispatch outbox {}: {}", row.getUuid(), e.getMessage());
            }
        }
    }

    /** Exposed for tests: one pass without the scheduler. */
    public int dispatchOnce() {
        List<NewsOutboxEntity> due = coreNewsService.findDueOutbox(batchSize);
        int sent = 0;
        Timestamp now = clock.now();
        for (NewsOutboxEntity row : due) {
            if (!coreNewsService.leaseOutbox(row.getId(), new Timestamp(now.getTime() + leaseMs))) {
                continue;
            }
            if (dispatchOne(row)) {
                sent++;
            }
        }
        return sent;
    }

    private boolean dispatchOne(NewsOutboxEntity row) {
        NewsDeliveryClient.DeliveryResult result = deliveryClient.deliver(row.getPayload());
        if (result.ok()) {
            coreNewsService.markOutboxSent(row.getId());
            return true;
        }
        int attempts = row.getAttempts() + 1;
        boolean terminal = attempts >= MAX_ATTEMPTS;
        long backoff = Math.min(MAX_BACKOFF_MS, BASE_BACKOFF_MS * (1L << Math.min(attempts, 10)));
        coreNewsService.markOutboxFailed(row.getId(), result.error(),
                new Timestamp(clock.nowMillis() + backoff), terminal);
        if (terminal) {
            log.error("Moderation delivery for outbox {} parked as FAILED after {} attempts: {}",
                    row.getUuid(), attempts, result.error());
        } else {
            log.info("Moderation delivery for outbox {} failed (attempt {}); retrying in {}s: {}",
                    row.getUuid(), attempts, Duration.ofMillis(backoff).toSeconds(), result.error());
        }
        return false;
    }
}
