package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.geointelli.ai.property.service.entity.IngestionJob;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.enums.ImportJobType;
import com.geointelli.ai.property.service.enums.RecordedSaleExclusion;
import com.geointelli.ai.property.service.repository.JdbcRecordedSaleRepository;
import com.geointelli.ai.property.service.repository.RecordedSaleMonth;
import com.geointelli.ai.property.service.service.IngestionJobContext;
import com.geointelli.ai.property.service.service.IngestionJobService.Counters;
import com.geointelli.ai.property.service.service.IngestionJobWorker;

import lombok.extern.slf4j.Slf4j;

/**
 * Runs a recorded sale prices job (SCRUM-220): for the months of the job, reads every recorded sale, keeps the
 * qualified residential ones, and replaces the monthly SALE rows of source {@value JdbcRecordedSaleRepository#SOURCE}
 * by ZIP and by county. The months are done in chunks of at most {@value #CHUNK_MONTHS}: each chunk is read in a
 * read-only transaction, then its rows are deleted and inserted in one transaction with the job progress, so a reader
 * sees a month either as before or as recomputed, and an interrupted job resumes after its last committed chunk.
 * The counters are sales: total read, completed = qualified, skipped = excluded. Each exclusion, and each unmapped
 * code, becomes a SKIPPED item of the job when it ends.
 */
@Component
@Slf4j
public class RecordedSalePriceJobWorker implements IngestionJobWorker {

    /** Months read and replaced per transaction: one year of sales is about 1.3 million rows. */
    static final int CHUNK_MONTHS = 12;
    static final String INVALID_PARAMETERS = "INVALID_PARAMETERS";
    /** Most unmapped codes listed one item each; the rest are summed in one item. */
    static final int MAX_UNMAPPED_ITEMS = 200;
    private static final int STEP_LENGTH = 120;

    private final JdbcRecordedSaleRepository repository;
    private final TransactionTemplate readTransaction;
    private final ObjectMapper objectMapper;
    private final SaleQualificationMapping mapping;
    private final BigDecimal priceFloor;
    private final Clock clock;

    @Autowired
    public RecordedSalePriceJobWorker(JdbcRecordedSaleRepository repository, PlatformTransactionManager transactions,
            ObjectMapper objectMapper,
            @Value("${market-evidence.recorded-sales.price-floor:10000}") BigDecimal priceFloor) {
        this(repository, transactions, objectMapper, SaleQualificationMapping.load(), priceFloor,
                Clock.system(RecordedSaleRules.ZONE));
    }

    RecordedSalePriceJobWorker(JdbcRecordedSaleRepository repository, PlatformTransactionManager transactions,
            ObjectMapper objectMapper, SaleQualificationMapping mapping, BigDecimal priceFloor, Clock clock) {
        this.repository = repository;
        this.readTransaction = new TransactionTemplate(transactions);
        this.readTransaction.setReadOnly(true);
        this.readTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.objectMapper = objectMapper;
        this.mapping = mapping;
        this.priceFloor = priceFloor;
        this.clock = clock;
        log.info("Sale qualification mapping {}: {}", mapping.version(), mapping.summary());
    }

    @Override
    public boolean supports(IngestionJob job) {
        return job.getJobType() == ImportJobType.RECORDED_SALE_STATISTICS;
    }

    @Override
    public Result run(IngestionJobContext context) throws Exception {
        YearMonth from;
        YearMonth to;
        try {
            JsonNode parameters = objectMapper.readTree(context.job().getParametersJson());
            from = YearMonth.parse(parameters.path("from").asText());
            to = YearMonth.parse(parameters.path("to").asText());
        } catch (JsonProcessingException | IllegalArgumentException | DateTimeParseException | NullPointerException invalid) {
            return Result.failed(INVALID_PARAMETERS, "The job has no valid {\"from\":\"yyyy-MM\",\"to\":\"yyyy-MM\"}");
        }
        LocalDate runDate = LocalDate.now(clock);
        YearMonth last = to.isAfter(YearMonth.from(runDate)) ? YearMonth.from(runDate) : to;
        if (from.isAfter(last)) {
            return Result.failed(INVALID_PARAMETERS, "from " + from + " is after " + last);
        }
        String sourceDataset = "sales table, sale-qualification-codes.csv " + mapping.version();
        String jobId = context.jobId().toString();

        Tally tally = Tally.resume(objectMapper, context.checkpointJson(), from);
        Counters counters = context.counters();
        for (YearMonth start = tally.next; !start.isAfter(last); start = tally.next) {
            context.checkWorker();
            YearMonth end = start.plusMonths(CHUNK_MONTHS - 1L).isAfter(last) ? last : start.plusMonths(CHUNK_MONTHS - 1L);
            // sales dated before 1900 or after the run date are counted once, with the first chunk
            boolean first = start.equals(from);
            RecordedSaleStatistics statistics;
            try {
                statistics = read(start, end, runDate, first);
            } catch (DataAccessException databaseError) {
                return fail(context, counters, start, databaseError);
            }
            var months = statistics.months();
            var windows = statistics.windows(start, end);
            tally.add(statistics, months, windows.size(), end.plusMonths(1));
            Counters before = counters;
            YearMonth chunkStart = start;
            YearMonth chunkEnd = end;
            try {
                counters = context.commit(() -> {
                            Instant now = Instant.now(clock);
                            repository.replaceMonths(chunkStart.atDay(1), chunkEnd.atDay(1), months, sourceDataset, runDate,
                                    jobId, now);
                            repository.replaceWindows(chunkStart.atDay(1), chunkEnd.atDay(1), windows, sourceDataset,
                                    runDate, jobId, now);
                            return before.plus(statistics.qualified(), statistics.excluded(), 0)
                                    .withTotal(before.total() + statistics.read());
                        }, step(chunkStart + ".." + chunkEnd + ": " + months.size() + " rows, " + windows.size()
                                + " 3-month rows from " + statistics.qualified() + " of " + statistics.read() + " sales"),
                        tally.json(objectMapper));
            } catch (DataAccessException databaseError) {
                return fail(context, counters, start, databaseError);
            }
        }

        tally.items(context);
        context.progress(counters, step("Done " + from + ".." + last + ": " + tally.zipRows + " ZIP, "
                + tally.countyRows + " county, " + tally.windowRows + " 3-month rows, " + counters.succeeded()
                + " of " + counters.total() + " sales qualified"), tally.json(objectMapper));
        log.info("Recorded sale prices job {} {}..{}: {} ZIP and {} county rows, {} of {} sales qualified, "
                + "exclusions {}, {} unmapped codes", jobId, from, last, tally.zipRows, tally.countyRows,
                counters.succeeded(), counters.total(), tally.exclusions, tally.unmapped.size());
        return Result.completed();
    }

    /**
     * Reads and groups the sales of the months in a read-only transaction of its own (the cursor needs one), plus the
     * 2 months before them, which only fill the 3-month windows (SCRUM-221).
     */
    RecordedSaleStatistics read(YearMonth start, YearMonth end, LocalDate runDate, boolean invalidDates) {
        LocalDate readFrom = start.minusMonths(JdbcRecordedSaleRepository.WINDOW_MONTHS - 1L).atDay(1);
        if (readFrom.isBefore(RecordedSaleRules.EARLIEST_SALE)) readFrom = RecordedSaleRules.EARLIEST_SALE;
        LocalDate from = readFrom;
        RecordedSaleStatistics statistics = new RecordedSaleStatistics(mapping, runDate, priceFloor, from,
                start.atDay(1));
        readTransaction.executeWithoutResult(status -> repository.streamSales(from, end.atEndOfMonth(),
                RecordedSaleRules.EARLIEST_SALE, invalidDates ? runDate : null, mapping.qualifiedCodes(), statistics));
        return statistics;
    }

    private Result fail(IngestionJobContext context, Counters counters, YearMonth start, DataAccessException error)
            throws InterruptedException {
        String text = CsvIngestionJobWorker.sanitize(error.getMostSpecificCause().getMessage());
        context.item("MONTHS " + start, "FAILED", CsvIngestionJobWorker.DATABASE_ERROR, text);
        context.progress(counters, step(start + ": failed"), context.checkpointJson());
        return Result.failed(CsvIngestionJobWorker.DATABASE_ERROR, start + ": " + text);
    }

    private static String step(String text) {
        return text.length() <= STEP_LENGTH ? text : text.substring(0, STEP_LENGTH);
    }

    /** What the committed chunks found, kept in the checkpoint so a resumed job reports the whole run. */
    static final class Tally {
        YearMonth next;
        int zipRows;
        int countyRows;
        int windowRows;
        int withoutZip;
        int withoutPricePerSqft;
        final EnumMap<RecordedSaleExclusion, Integer> exclusions = new EnumMap<>(RecordedSaleExclusion.class);
        final Map<String, Integer> unmapped = new TreeMap<>();

        static Tally resume(ObjectMapper objectMapper, String checkpointJson, YearMonth from) {
            Tally tally = new Tally();
            tally.next = from;
            if (checkpointJson == null || checkpointJson.isBlank()) return tally;
            try {
                JsonNode node = objectMapper.readTree(checkpointJson);
                if (!node.hasNonNull("next")) return tally;
                YearMonth next = YearMonth.parse(node.get("next").asText());
                if (next.isBefore(from)) return tally;
                tally.next = next;
                tally.zipRows = node.path("zipRows").asInt();
                tally.countyRows = node.path("countyRows").asInt();
                tally.windowRows = node.path("windowRows").asInt();
                tally.withoutZip = node.path("withoutZip").asInt();
                tally.withoutPricePerSqft = node.path("withoutPricePerSqft").asInt();
                node.path("exclusions").fields().forEachRemaining(e ->
                        tally.exclusions.put(RecordedSaleExclusion.valueOf(e.getKey()), e.getValue().asInt()));
                node.path("unmapped").fields().forEachRemaining(e -> tally.unmapped.put(e.getKey(), e.getValue().asInt()));
            } catch (JsonProcessingException | IllegalArgumentException | DateTimeParseException unreadable) {
                Tally fresh = new Tally();
                fresh.next = from;
                return fresh;
            }
            return tally;
        }



        void add(RecordedSaleStatistics statistics, java.util.List<RecordedSaleMonth> months, int windows,
                 YearMonth newNext) {
            next = newNext;
            windowRows += windows;
            for (RecordedSaleMonth month : months) {
                if (month.level() == MarketGeographyLevel.ZIP) zipRows++;
                else countyRows++;
            }
            withoutZip += statistics.withoutZip();
            withoutPricePerSqft += statistics.withoutPricePerSqft();
            statistics.exclusions().forEach((exclusion, count) -> exclusions.merge(exclusion, count, Integer::sum));
            statistics.unmappedCodes().forEach((code, count) -> unmapped.merge(code, count, Integer::sum));
        }

        String json(ObjectMapper objectMapper) {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("next", next.toString());
            node.put("zipRows", zipRows);
            node.put("countyRows", countyRows);
            node.put("windowRows", windowRows);
            node.put("withoutZip", withoutZip);
            node.put("withoutPricePerSqft", withoutPricePerSqft);
            ObjectNode excluded = node.putObject("exclusions");
            exclusions.forEach((exclusion, count) -> excluded.put(exclusion.name(), count));
            ObjectNode codes = node.putObject("unmapped");
            unmapped.forEach(codes::put);
            return node.toString();
        }

        /** One SKIPPED item per exclusion and per unmapped code (county FIPS and code), and the partial uses. */
        void items(IngestionJobContext context) {
            exclusions.forEach((exclusion, count) -> context.item("EXCLUDED " + exclusion.name(), "SKIPPED",
                    exclusion.name(), count + " sales: " + exclusion.getDescription()));
            int listed = 0;
            int rest = 0;
            int restSales = 0;
            for (Map.Entry<String, Integer> code : unmapped.entrySet()) {
                if (listed++ < MAX_UNMAPPED_ITEMS) {
                    context.item("UNMAPPED " + code.getKey(), "SKIPPED", RecordedSaleExclusion.UNMAPPED_CODE.name(),
                            code.getValue() + " sales of county " + code.getKey().replace(" ", " with code '") + "' have "
                                    + "no rule in " + SaleQualificationMapping.RESOURCE);
                } else {
                    rest++;
                    restSales += code.getValue();
                }
            }
            if (rest > 0) {
                context.item("UNMAPPED (more)", "SKIPPED", RecordedSaleExclusion.UNMAPPED_CODE.name(), rest
                        + " more unmapped codes with " + restSales + " sales");
            }
            if (withoutZip > 0) {
                context.item("QUALIFIED WITHOUT ZIP", "SKIPPED", "NO_ZIP", withoutZip + " qualified sales have no "
                        + "5-digit ZIP: counted in their county rows only");
            }
            if (withoutPricePerSqft > 0) {
                context.item("QUALIFIED WITHOUT AREA", "SKIPPED", "NO_HEATED_AREA", withoutPricePerSqft + " qualified "
                        + "sales have no heated area of 200-20,000 sq ft: in the prices, not in the price per sq ft");
            }
        }
    }
}
