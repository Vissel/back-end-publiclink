package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.core.service.CoreNewsService;
import com.qrpublic.apartment.news.core.service.NewsClock;
import com.qrpublic.apartment.news.entity.NewsModerationRequestEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;

/**
 * The deadline enforcement loop.
 *
 * <p>
 * Every tick it takes a bounded batch of requests whose deadline has passed and
 * settles each one in its OWN short transaction. Batching the scan keeps the
 * query cheap; settling one by one keeps a single poisonous row from rolling
 * back the whole sweep and keeps row locks short.
 *
 * <p>
 * The worker deletes UNCONDITIONALLY at the deadline — there is no opt-out, no
 * grace period and no dependency on delivery succeeding. That is the behaviour
 * administrators are warned about when they pick a deadline.
 *
 * <p>
 * Safety properties: persisted PENDING state survives a restart; the row lock
 * plus the status guard in {@code close} mean a second instance ticking at the
 * same moment produces neither a duplicate deletion nor a duplicate audit row.
 */
@Slf4j
@Component
public class NewsModerationWorker {

    @Autowired
    private CoreNewsService coreNewsService;

    @Autowired
    private NewsClock clock;

    @Value("${news.moderation.batch-size:100}")
    private int batchSize;

    @Scheduled(fixedDelayString = "${news.moderation.scan-ms:60000}", initialDelayString = "${news.moderation.initial-delay-ms:20000}")
    public void sweep() {
        List<NewsModerationRequestEntity> due;
        try {
            due = coreNewsService.findDueRequests(batchSize);
        } catch (RuntimeException e) {
            log.warn("Unable to read due moderation requests: {}", e.getMessage());
            return;
        }
        if (due.isEmpty()) {
            return;
        }
        int settled = 0;
        for (NewsModerationRequestEntity request : due) {
            try {
                if (coreNewsService.enforceDeadline(request.getId())) {
                    settled++;
                }
            } catch (RuntimeException e) {
                // One bad row must not stop the batch; the next tick retries it.
                log.error("Unable to enforce deadline of request {}: {}", request.getUuid(),
                        e.getMessage());
            }
        }
        if (settled > 0) {
            log.info("Moderation sweep settled {} of {} due requests", settled, due.size());
        }
    }

    /** Exposed for tests and for an operator-triggered sweep. */
    public int sweepOnce() {
        Timestamp now = clock.now();
        List<NewsModerationRequestEntity> due = coreNewsService.findDueRequests(batchSize);
        int settled = 0;
        for (NewsModerationRequestEntity request : due) {
            if (coreNewsService.enforceDeadline(request.getId())) {
                settled++;
            }
        }
        log.debug("Manual moderation sweep at {} settled {}", now, settled);
        return settled;
    }
}
