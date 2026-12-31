package com.geointelli.ai.property.service.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.geointelli.ai.property.service.service.AmenityIndexService;

/**
 * Fills the amenity index of the property search (migration V78) two minutes after the application starts when it is
 * empty, so a freshly applied V78 is filled without a manual step. Later rebuilds are asked for by an admin
 * ({@code POST /api/admin/amenity-index/refresh}). On by default; {@code search.amenities.refresh.enabled=false}
 * turns it off.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(prefix = "search.amenities.refresh", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class AmenityIndexScheduler {

    private final AmenityIndexService service;

    public AmenityIndexScheduler(AmenityIndexService service) {
        this.service = service;
    }

    /** Once, after startup: only when the index is empty, so a restart does not read every feature again. */
    @Scheduled(initialDelayString = "${search.amenities.refresh.initial-delay-millis:120000}",
            fixedDelay = Long.MAX_VALUE)
    public void fillWhenEmpty() {
        if (!service.isBuilt()) service.refreshQuietly("startup, index empty");
    }
}
