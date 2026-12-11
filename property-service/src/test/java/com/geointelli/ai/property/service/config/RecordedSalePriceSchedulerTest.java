package com.geointelli.ai.property.service.config;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.YearMonth;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.ImportJobDTO;
import com.geointelli.ai.property.service.service.IngestionLaunchService;
import com.geointelli.ai.property.service.service.impl.RecordedSaleRules;

/** The daily refresh of the recent months of recorded sale prices (SCRUM-220). */
class RecordedSalePriceSchedulerTest {

    private final IngestionLaunchService launchService = mock(IngestionLaunchService.class);

    @Test
    @DisplayName("The refresh queues the current month and the five before it")
    void queuesLastSixMonths() {
        when(launchService.startRecordedSalePrices(any(), any(), any())).thenReturn(new ImportJobDTO());
        new RecordedSalePriceScheduler(launchService, 6).refresh();
        YearMonth current = YearMonth.now(RecordedSaleRules.ZONE);
        verify(launchService).startRecordedSalePrices(current.minusMonths(5), current, "scheduler");
    }

    @Test
    @DisplayName("A job already running is not an error; fewer than one month is refused at startup")
    void busyIsQuiet() {
        when(launchService.startRecordedSalePrices(any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "already queued or running"));
        new RecordedSalePriceScheduler(launchService, 1).refresh();
        YearMonth current = YearMonth.now(RecordedSaleRules.ZONE);
        verify(launchService).startRecordedSalePrices(current, current, "scheduler");
        assertThrows(IllegalArgumentException.class, () -> new RecordedSalePriceScheduler(launchService, 0));
    }
}
