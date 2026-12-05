package com.qrpublic.apartment;

import com.qrpublic.apartment.product.ProductMediaBackfill;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.annotation.EnableScheduling;

@Slf4j
@SpringBootApplication
@EnableScheduling
// @EnableRabbit
public class PublicLinkApplication extends SpringBootServletInitializer {

    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(PublicLinkApplication.class, args);
        if (!ProductMediaBackfill.isRequested(args)) {
            return;
        }
        // Moving product media onto the disk is an operator action, never a side
        // effect of a start, so it needs the flag on the command line and the
        // process ends with the pass: staying up afterwards would serve traffic
        // from a process that was launched as a migration.
        int exitCode = 0;
        try {
            ProductMediaBackfill.Summary summary = context.getBean(ProductMediaBackfill.class)
                    .run(ProductMediaBackfill.optionsFrom(args));
            log.info("Product media backfill done: {} migrated, {} skipped, cursor {}",
                    summary.migrated(), summary.skipped(), summary.lastId());
        } catch (RuntimeException e) {
            log.error("Product media backfill aborted", e);
            exitCode = 1;
        }
        SpringApplication.exit(context, () -> 0);
        System.exit(exitCode);
    }

    @Override
    protected SpringApplicationBuilder configure(SpringApplicationBuilder application) {
        return application.sources(PublicLinkApplication.class);
    }

}
