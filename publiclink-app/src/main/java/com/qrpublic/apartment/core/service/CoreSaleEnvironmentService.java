package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;

/**
 * Core service for sale environment state transitions.
 * Used by scheduler and other services to manage environment lifecycle.
 */
@Slf4j
@Service
public class CoreSaleEnvironmentService {

    @Autowired
    private SaleEnvironmentRepository saleEnvironmentRepository;

    @Autowired
    private CorePaymentPlanService corePaymentPlanService;

    /**
     * Expires a sale environment: sets state to false and endedAt to the given
     * time, and returns the plan slot the link was holding - a plan sells N
     * links at a time, so an ended link must free its slot for a replacement
     * inside the paid window. The update only matches a still-running row, so
     * the release happens exactly once per environment even though two paths
     * (seller close, scheduler) arrive here.
     *
     * @param envId the environment ID
     * @param now   the current timestamp from DB timezone
     * @return number of rows updated (1 if the live->closed transition happened)
     */
    @Transactional
    public int expireEnvironment(String envId, Timestamp now) {
        log.info("Expiring environment envId={}, endedAt={}", envId, now);
        SaleEnvironment env = saleEnvironmentRepository.findById(envId).orElse(null);
        int updated = saleEnvironmentRepository.expireEnvironment(envId, now);
        if (updated > 0) {
            log.info("Environment expired successfully: envId={}", envId);
            if (env != null && env.getPlanUserCode() != null && !env.getPlanUserCode().isBlank()) {
                corePaymentPlanService.releaseOne(env.getPlanUserCode());
            }
        } else {
            log.warn("No running environment found to expire: envId={}", envId);
        }
        return updated;
    }

    /**
     * Finds all active environments whose willEndedAt is before the given
     * timestamp.
     *
     * @param now the current timestamp from DB timezone
     * @return list of expired but still active environments
     */
    @Transactional(readOnly = true)
    public List<SaleEnvironment> findExpiredActiveEnvironments(Timestamp now) {
        return saleEnvironmentRepository.findExpiredEnvironments(now);
    }

    /**
     * Nulls the closing stamp of a reactivated environment. The column is not
     * JPA-writable, so this is the only way a link brought back to life can stop
     * reporting the end it was closed at.
     */
    @Transactional
    public void clearEndedAt(String envId) {
        saleEnvironmentRepository.clearEndedAt(envId);
    }
}
