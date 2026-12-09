package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.entity.IngestionJob;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.enums.ImportJobType;
import com.geointelli.ai.property.service.enums.IngestionDataset;
import com.geointelli.ai.property.service.repository.JdbcRecordedSaleRepository;
import com.geointelli.ai.property.service.repository.RecordedSale;
import com.geointelli.ai.property.service.repository.RecordedSaleMonth;
import com.geointelli.ai.property.service.service.IngestionInputStore;
import com.geointelli.ai.property.service.service.IngestionJobContext;
import com.geointelli.ai.property.service.service.IngestionJobService;
import com.geointelli.ai.property.service.service.IngestionJobService.Counters;
import com.geointelli.ai.property.service.service.IngestionJobWorker.Result;

/**
 * Recorded sale prices jobs (SCRUM-220): months in chunks, each replaced in one transaction with the progress; since
 * SCRUM-221 with the 3-month windows ending in the chunk, read with the 2 months before it.
 */
class RecordedSalePriceJobWorkerTest {

    @TempDir Path directory;
    private JdbcRecordedSaleRepository repository;
    private IngestionJobService jobService;
    private PlatformTransactionManager transactionManager;
    private RecordedSalePriceJobWorker worker;
    private IngestionJob job;
    /** Sales the mocked read returns, filtered by the months asked for. */
    private final List<RecordedSale> sales = new ArrayList<>();

    @BeforeEach
    void setUp() {
        repository = mock(JdbcRecordedSaleRepository.class);
        jobService = mock(IngestionJobService.class);
        when(jobService.recordProgress(any(), anyString(), any(), any(), any(), any())).thenReturn(1);
        transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(invocation -> mock(TransactionStatus.class));
        Clock clock = Clock.fixed(Instant.parse("2026-12-06T15:00:00Z"), RecordedSaleRules.ZONE);
        worker = new RecordedSalePriceJobWorker(repository, transactionManager, new ObjectMapper(),
                SaleQualificationMapping.load(), RecordedSaleRules.DEFAULT_PRICE_FLOOR, clock);
        doAnswer(invocation -> {
            LocalDate from = invocation.getArgument(0);
            LocalDate to = invocation.getArgument(1);
            Consumer<RecordedSale> consumer = invocation.getArgument(5);
            sales.stream().filter(s -> !s.saleDate().isBefore(from) && !s.saleDate().isAfter(to)).forEach(consumer);
            return null;
        }).when(repository).streamSales(any(), any(), any(), any(), any(), any());
        job = new IngestionJob();
        job.setId(UUID.randomUUID());
        job.setJobType(ImportJobType.RECORDED_SALE_STATISTICS);
        job.setDataset(IngestionDataset.RECORDED_SALE_PRICES);
        job.setInputStorage("NONE");
        job.setStatus("RUNNING");
        job.setParametersJson("{\"from\":\"2024-01\",\"to\":\"2025-06\"}");
    }

    private IngestionJobContext context() {
        IngestionInputStore store = new IngestionInputStore() {
            @Override public String storageType() { return "NONE"; }
            @Override public String scope() { return "test"; }
            @Override public String locationFor(UUID jobId) { return null; }
            @Override public StoredInput store(String location, String name, InputStream content, long size) { throw new UnsupportedOperationException(); }
            @Override public Optional<StoredInput> describe(String location, String name) { return Optional.empty(); }
            @Override public Path materialize(String location, String name, Path workDir) { throw new UnsupportedOperationException(); }
            @Override public void deleteAll(String location) { }
        };
        return new IngestionJobContext(job, "worker-1", jobService, store, new TransactionTemplate(transactionManager),
                Duration.ofMinutes(10), directory, new AtomicBoolean(true));
    }

    private static RecordedSale sale(String date, String code, String price) {
        return new RecordedSale(1L, LocalDate.parse(date), new BigDecimal(price), code, null, 10L, "12086", "0101",
                new BigDecimal("1000"), "33139", false, false);
    }

    @SuppressWarnings("unchecked")
    private ArgumentCaptor<List<RecordedSaleMonth>> rows() {
        return ArgumentCaptor.forClass(List.class);
    }

    @Test
    @DisplayName("Only recorded sale prices jobs are handled")
    void supportsOwnJobsOnly() {
        assertTrue(worker.supports(job));
        job.setJobType(ImportJobType.SCHOOL_SCORING);
        assertFalse(worker.supports(job));
    }

    @Test
    @DisplayName("The months are replaced a year at a time, even the months without a qualified sale")
    void replacesEveryMonthInChunks() throws Exception {
        sales.add(sale("2024-03-10", "Q", "300000"));
        sales.add(sale("2024-03-20", "Q", "500000"));
        sales.add(sale("2024-03-21", "U", "100"));
        sales.add(sale("2025-02-01", "ZZ", "400000"));

        Result result = worker.run(context());

        assertEquals("COMPLETED", result.status());
        ArgumentCaptor<List<RecordedSaleMonth>> rows = rows();
        verify(repository).replaceMonths(eq(LocalDate.of(2024, 1, 1)), eq(LocalDate.of(2024, 12, 1)), rows.capture(),
                any(), eq(LocalDate.of(2026, 12, 6)), eq(job.getId().toString()), any());
        verify(repository).replaceMonths(eq(LocalDate.of(2025, 1, 1)), eq(LocalDate.of(2025, 6, 1)),
                eq(List.of()), any(), any(), any(), any());
        // SCRUM-221: the windows ending March, April and May 2024 hold the March sales, for the county and the ZIP
        ArgumentCaptor<List<RecordedSaleMonth>> windows = rows();
        verify(repository).replaceWindows(eq(LocalDate.of(2024, 1, 1)), eq(LocalDate.of(2024, 12, 1)),
                windows.capture(), any(), eq(LocalDate.of(2026, 12, 6)), eq(job.getId().toString()), any());
        assertEquals(6, windows.getValue().size());
        assertEquals(List.of(LocalDate.of(2024, 3, 1), LocalDate.of(2024, 4, 1), LocalDate.of(2024, 5, 1)),
                windows.getValue().stream().map(RecordedSaleMonth::month).distinct().sorted().toList());
        verify(repository).replaceWindows(eq(LocalDate.of(2025, 1, 1)), eq(LocalDate.of(2025, 6, 1)),
                eq(List.of()), any(), any(), any(), any());
        List<RecordedSaleMonth> first = rows.getValue();
        assertEquals(2, first.size(), "Miami-Dade and ZIP 33139 in March 2024");
        assertEquals(MarketGeographyLevel.COUNTY, first.get(0).level());
        assertEquals(new BigDecimal("400000.00"), first.get(0).medianPrice());
        assertEquals(2, first.get(1).saleCount());
        // each chunk is read from 2 months before it (SCRUM-221); sales dated before 1900 or after the run date are
        // read with the first chunk only
        verify(repository).streamSales(eq(LocalDate.of(2023, 11, 1)), eq(LocalDate.of(2024, 12, 31)), any(),
                eq(LocalDate.of(2026, 12, 6)), any(), any());
        verify(repository).streamSales(eq(LocalDate.of(2024, 11, 1)), eq(LocalDate.of(2025, 6, 30)), any(), isNull(),
                any(), any());
        // two read-only reads, then the two chunks and the summary, each committed with the progress
        verify(transactionManager, times(5)).commit(any());
        verify(jobService, times(3)).recordProgress(any(), any(), any(), any(), any(), any());
        ArgumentCaptor<Counters> counters = ArgumentCaptor.forClass(Counters.class);
        verify(jobService, atLeastOnce()).recordProgress(any(), any(), counters.capture(), any(), any(), any());
        assertEquals(new Counters(4, 2, 2, 0), counters.getValue(), "4 sales read, 2 qualified, 2 excluded");
        verify(jobService).addItem(job.getId(), "EXCLUDED EXCLUDED_CODE", "SKIPPED", "EXCLUDED_CODE",
                "1 sales: " + com.geointelli.ai.property.service.enums.RecordedSaleExclusion.EXCLUDED_CODE.getDescription());
        verify(jobService).addItem(eq(job.getId()), eq("UNMAPPED 12086 ZZ"), eq("SKIPPED"), eq("UNMAPPED_CODE"),
                eq("1 sales of county 12086 with code 'ZZ' have no rule in market/sale-qualification-codes.csv"));
    }

    @Test
    @DisplayName("SCRUM-221: sales of the 2 months before the chunk fill its windows, never its months or counts")
    void lookBackFillsWindowsOnly() throws Exception {
        job.setParametersJson("{\"from\":\"2024-01\",\"to\":\"2024-03\"}");
        sales.add(sale("2023-12-15", "Q", "300000"));
        sales.add(sale("2024-01-10", "Q", "500000"));

        assertEquals("COMPLETED", worker.run(context()).status());

        ArgumentCaptor<List<RecordedSaleMonth>> months = rows();
        verify(repository).replaceMonths(eq(LocalDate.of(2024, 1, 1)), eq(LocalDate.of(2024, 3, 1)), months.capture(),
                any(), any(), any(), any());
        assertEquals(2, months.getValue().size(), "January 2024 only, for the county and the ZIP");
        assertTrue(months.getValue().stream().allMatch(m -> m.month().equals(LocalDate.of(2024, 1, 1))
                && m.saleCount() == 1));
        ArgumentCaptor<List<RecordedSaleMonth>> windows = rows();
        verify(repository).replaceWindows(eq(LocalDate.of(2024, 1, 1)), eq(LocalDate.of(2024, 3, 1)),
                windows.capture(), any(), any(), any(), any());
        RecordedSaleMonth january = windows.getValue().stream()
                .filter(w -> w.level() == MarketGeographyLevel.ZIP && w.month().equals(LocalDate.of(2024, 1, 1)))
                .findFirst().orElseThrow();
        // November 2023 - January 2024: the December sale is in, (300000 + 500000) / 2
        assertEquals(2, january.saleCount());
        assertEquals(new BigDecimal("400000.00"), january.medianPrice());
        RecordedSaleMonth march = windows.getValue().stream()
                .filter(w -> w.level() == MarketGeographyLevel.ZIP && w.month().equals(LocalDate.of(2024, 3, 1)))
                .findFirst().orElseThrow();
        assertEquals(1, march.saleCount(), "January - March 2024");
        ArgumentCaptor<Counters> counters = ArgumentCaptor.forClass(Counters.class);
        verify(jobService, atLeastOnce()).recordProgress(any(), any(), counters.capture(), any(), any(), any());
        assertEquals(new Counters(1, 1, 0, 0), counters.getValue(), "the December sale is counted by its own chunk");
    }

    @Test
    @DisplayName("Months after the current one are not read; a run of one month is one transaction")
    void stopsAtCurrentMonth() throws Exception {
        job.setParametersJson("{\"from\":\"2026-12\",\"to\":\"2027-03\"}");

        assertEquals("COMPLETED", worker.run(context()).status());

        verify(repository).replaceMonths(eq(LocalDate.of(2026, 12, 1)), eq(LocalDate.of(2026, 12, 1)), any(), any(),
                any(), any(), any());
        verify(repository, times(1)).replaceMonths(any(), any(), any(), any(), any(), any(), any());
        verify(repository, times(1)).replaceWindows(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("A resumed job starts after its last committed chunk and reports the counts of the whole run")
    void resumesAfterCheckpoint() throws Exception {
        job.setCheckpointJson("{\"next\":\"2025-01\",\"zipRows\":5,\"countyRows\":3,\"exclusions\":"
                + "{\"BLANK_CODE\":7},\"unmapped\":{\"12086 ZZ\":2}}");
        sales.add(sale("2025-02-01", "ZZ", "400000"));

        assertEquals("COMPLETED", worker.run(context()).status());

        verify(repository, times(1)).replaceMonths(any(), any(), any(), any(), any(), any(), any());
        verify(repository).replaceMonths(eq(LocalDate.of(2025, 1, 1)), eq(LocalDate.of(2025, 6, 1)), any(), any(),
                any(), any(), any());
        verify(jobService).addItem(eq(job.getId()), eq("EXCLUDED BLANK_CODE"), eq("SKIPPED"), eq("BLANK_CODE"), any());
        verify(jobService).addItem(eq(job.getId()), eq("UNMAPPED 12086 ZZ"), eq("SKIPPED"), eq("UNMAPPED_CODE"),
                eq("3 sales of county 12086 with code 'ZZ' have no rule in market/sale-qualification-codes.csv"));
    }

    @Test
    @DisplayName("Invalid parameters fail the job without reading; a database error fails it with an item")
    void failures() throws Exception {
        job.setParametersJson("{\"from\":\"2024-13\"}");
        Result invalid = worker.run(context());
        assertEquals("FAILED", invalid.status());
        assertEquals(RecordedSalePriceJobWorker.INVALID_PARAMETERS, invalid.errorCode());
        verify(repository, never()).streamSales(any(), any(), any(), any(), any(), any());

        job.setParametersJson("{\"from\":\"2025-01\",\"to\":\"2025-02\"}");
        doThrow(new DataIntegrityViolationException("boom")).when(repository)
                .replaceMonths(any(), any(), any(), any(), any(), any(), any());
        Result failed = worker.run(context());
        assertEquals("FAILED", failed.status());
        assertEquals(CsvIngestionJobWorker.DATABASE_ERROR, failed.errorCode());
        verify(jobService).addItem(eq(job.getId()), eq("MONTHS 2025-01"), eq("FAILED"),
                eq(CsvIngestionJobWorker.DATABASE_ERROR), any());
    }
}
