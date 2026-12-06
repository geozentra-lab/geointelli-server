package com.geointelli.ai.property.service.config;

import java.time.YearMonth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.ImportJobDTO;
import com.geointelli.ai.property.service.service.IngestionLaunchService;
import com.geointelli.ai.property.service.service.impl.RecordedSaleRules;

import lombok.extern.slf4j.Slf4j;

/**
 * Recomputes the monthly sale prices of the last months (SCRUM-220) once a day, so late-recorded sales and new
 * qualification codes reach the recent months: queues a recorded sale prices job for the current month and the
 * {@code months - 1} before it. On by default; {@code market-evidence.recorded-sales.refresh.enabled=false} turns it
 * off. The backfill of older months is started by an admin ({@code POST /api/admin/market-evidence/recorded-sales/refresh}).
 */
@Component
@EnableScheduling
@Slf4j
@ConditionalOnProperty(prefix = "market-evidence.recorded-sales.refresh", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class RecordedSalePriceScheduler {

    static final String CREATED_BY = "scheduler";

    private final IngestionLaunchService launchService;
    private final int months;

    public RecordedSalePriceScheduler(IngestionLaunchService launchService,
            @Value("${market-evidence.recorded-sales.refresh.months:6}") int months) {
        if (months < 1) throw new IllegalArgumentException("market-evidence.recorded-sales.refresh.months must be 1 or more");
        this.launchService = launchService;
        this.months = months;
    }

    @Scheduled(initialDelayString = "${market-evidence.recorded-sales.refresh.initial-delay-millis:900000}",
            fixedDelayString = "${market-evidence.recorded-sales.refresh.delay-millis:86400000}")
    public void refresh() {
        YearMonth to = YearMonth.now(RecordedSaleRules.ZONE);
        YearMonth from = to.minusMonths(months - 1L);
        try {
            ImportJobDTO job = launchService.startRecordedSalePrices(from, to, CREATED_BY);
            log.info("Recorded sale prices of {}..{} queued as job {}", from, to, job.getId());
        } catch (ResponseStatusException notQueued) {
            log.info("Recorded sale prices of {}..{} not queued: {}", from, to, notQueued.getReason());
        } catch (RuntimeException error) {
            log.warn("Recorded sale prices of {}..{} not queued: {}", from, to, error.toString());
        }
    }
}
