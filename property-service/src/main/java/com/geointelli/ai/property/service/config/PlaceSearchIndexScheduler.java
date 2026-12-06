package com.geointelli.ai.property.service.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.geointelli.ai.property.service.service.PlaceSearchIndexService;

/**
 * Builds the place-name index of the unified map search (SCRUM-219) one minute after the application starts, so a
 * freshly applied migration V64 is filled without a manual step, then once a day, so "has data" follows the property
 * imports. On by default; {@code search.places.refresh.enabled=false} turns it off (the rebuild after a boundary
 * import still runs).
 */
@Component
@EnableScheduling
@ConditionalOnProperty(prefix = "search.places.refresh", name = "enabled", havingValue = "true", matchIfMissing = true)
public class PlaceSearchIndexScheduler {

    private final PlaceSearchIndexService service;

    public PlaceSearchIndexScheduler(PlaceSearchIndexService service) {
        this.service = service;
    }

    @Scheduled(initialDelayString = "${search.places.refresh.initial-delay-millis:60000}",
            fixedDelayString = "${search.places.refresh.delay-millis:86400000}")
    public void refresh() {
        service.refreshQuietly("scheduled");
    }
}
