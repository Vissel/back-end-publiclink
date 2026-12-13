package com.qrpublic.apartment.core.linkBuilder;

import com.qrpublic.apartment.constant.LinkConstant;
import com.qrpublic.apartment.core.model.LinkModel;
import com.qrpublic.apartment.core.model.UserModel;
import com.qrpublic.apartment.core.service.CoreTimezoneService;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import com.qrpublic.apartment.service.LinkService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * One-off, idempotent data recheck for the short-link mechanism (changeset
 * 053).
 *
 * <p>
 * Brings the environments created before the slug existed up to the new
 * contract:
 * <ul>
 * <li>every row without a slug gets one minted from its seller name and first
 * product title;</li>
 * <li>every row whose stored token is empty (the legacy create path stored an
 * empty string, so its link never worked) gets a real token, valid until its
 * planned end or for the configured link lifetime when that end has
 * passed.</li>
 * </ul>
 *
 * <p>
 * Safe to run on every startup: rows that already satisfy the contract are
 * skipped, and a single failing row is logged instead of aborting the boot.
 * Disable with {@code link.slug.backfill.enabled=false}.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "link.slug.backfill.enabled", havingValue = "true", matchIfMissing = true)
public class SlugBackfillRunner implements ApplicationRunner {

    @Autowired
    private SaleEnvironmentRepository saleEnvironmentRepository;

    @Autowired
    private LinkSlugService linkSlugService;

    @Autowired
    private LinkService linkService;

    @Autowired
    private CoreUserService coreUserService;

    @Autowired
    private CoreTimezoneService coreTimezoneService;

    @Value("${link.auth.expired}")
    private long linkAuthExpiredMillis;

    @Override
    public void run(ApplicationArguments args) {
        try {
            backfill();
        } catch (Exception e) {
            // Never let the data recheck keep the service from booting.
            log.warn("Short-link backfill aborted", e);
        }
    }

    private void backfill() {
        final List<SaleEnvironment> environments;
        try {
            environments = saleEnvironmentRepository.findAllWithProducts();
        } catch (Exception e) {
            log.warn("Short-link backfill skipped: environments could not be loaded", e);
            return;
        }
        if (environments == null || environments.isEmpty()) {
            return;
        }

        int slugs = 0;
        int tokens = 0;
        for (SaleEnvironment env : environments) {
            boolean dirty = false;
            try {
                if (env.getSlug() == null || env.getSlug().isBlank()) {
                    env.setSlug(linkSlugService.mintSlug(displayNameOf(env), firstProductNameOf(env)));
                    slugs++;
                    dirty = true;
                }
                if (env.getPublicLink() == null || env.getPublicLink().isBlank()) {
                    if (mintToken(env)) {
                        tokens++;
                        dirty = true;
                    }
                }
                if (dirty) {
                    saleEnvironmentRepository.save(env);
                }
            } catch (Exception e) {
                log.warn("Short-link backfill failed for environment [{}]",
                        env.getEnvId(), e);
            }
        }
        if (slugs > 0 || tokens > 0) {
            log.info("Short-link backfill done: {} slug(s) and {} token(s) minted", slugs, tokens);
        }
    }

    /**
     * Gives a token-less environment a working token; false when it has no request
     * UUID.
     */
    private boolean mintToken(SaleEnvironment env) {
        Request request = env.getRequest();
        if (request == null || request.getReqUUID() == null || request.getReqUUID().isBlank()) {
            return false;
        }
        final String owner = request.getSellerName() == null ? "" : request.getSellerName();
        final Date now = coreTimezoneService.getNow();
        final Date end = env.getWillEndedAt() != null && env.getWillEndedAt().after(now)
                ? env.getWillEndedAt()
                : new Date(now.getTime() + linkAuthExpiredMillis);
        LinkModel model = linkService.generateSecureUrlUntil(
                request.getReqUUID(), Map.of(LinkConstant.PARAM_USERNAME, owner), end);
        env.setPublicLink(model.getToken());
        return true;
    }

    private String displayNameOf(SaleEnvironment env) {
        Request request = env.getRequest();
        String username = request == null ? null : request.getSellerName();
        if (username == null || username.isBlank()) {
            return null;
        }
        try {
            UserModel user = coreUserService.findByUsername(username);
            if (user != null && user.getName() != null && !user.getName().isBlank()) {
                return user.getName();
            }
        } catch (Exception e) {
            log.debug("Could not resolve display name for seller [{}]", username, e);
        }
        return username;
    }

    private String firstProductNameOf(SaleEnvironment env) {
        Request request = env.getRequest();
        List<Product> products = request == null ? null : request.getProducts();
        return products == null || products.isEmpty() ? null : products.get(0).getProductName();
    }
}
