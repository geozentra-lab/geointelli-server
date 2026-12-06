package com.geointelli.ai.property.service.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.IndicatorDTO;
import com.geointelli.ai.property.service.entity.MarketEvidenceObservation;
import com.geointelli.ai.property.service.entity.MarketEvidenceType;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.entity.MarketObservationKind;
import com.geointelli.ai.property.service.enums.RecordedSaleExclusion;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;
import com.geointelli.ai.property.service.service.impl.MarketInventoryDemandServiceImpl;
import com.geointelli.ai.property.service.service.impl.RecordedSaleRules;
import com.geointelli.ai.property.service.service.impl.RecordedSaleStatistics;
import com.geointelli.ai.property.service.service.impl.SaleQualificationMapping;

/**
 * Opt-in checks of the recorded sale prices of SCRUM-220 ({@link JdbcRecordedSaleRepository} and the rules) on a real
 * PostgreSQL database, with market_evidence_observations created from migration V48 and the columns of states,
 * counties, properties, addresses and sales that the job reads. Same rules as MapHeatmapDatabaseTest: a schema of
 * its own on a dedicated local test database whose name ends with _test, dropped afterwards.
 * Fixture: Miami-Dade sales of October and November 2025 that each rule must keep or exclude (a repeated row, dates
 * before 1900 and after the run date, blank, unmapped, unqualified and multi-parcel codes, one deed on two parcels,
 * a price under the floor, a commercial parcel), a sale without address, and one Broward sale.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RecordedSalePriceDatabaseTest {

    private static final String SCHEMA = "recorded_sales_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final LocalDate RUN = LocalDate.of(2026, 12, 6);
    private static final LocalDate OCT = LocalDate.of(2025, 10, 1);
    private static final LocalDate NOV = LocalDate.of(2025, 11, 1);
    private static final LocalDate DEC = LocalDate.of(2025, 12, 1);
    private static final SaleQualificationMapping MAPPING = SaleQualificationMapping.load();

    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;
    private static JdbcRecordedSaleRepository repository;

    @BeforeAll
    static void prepare() throws Exception {
        String url = System.getenv("ENVIRONMENTAL_TEST_DB_URL");
        if (!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/[A-Za-z0-9_]+_test")) {
            throw new IllegalStateException("Only a dedicated local database whose name ends with _test is allowed");
        }
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(url);
        dataSource.setUser(System.getenv("DB_USER"));
        dataSource.setPassword(System.getenv("DB_PASSWORD"));
        dataSource.setCurrentSchema(SCHEMA + ",public");
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
        }
        jdbc = new JdbcTemplate(dataSource);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        repository = new JdbcRecordedSaleRepository(jdbc);
        jdbc.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, name varchar(100) NOT NULL)");
        jdbc.execute("CREATE TABLE counties (id bigint PRIMARY KEY, state_id bigint NOT NULL REFERENCES states(id), "
                + "name varchar(100) NOT NULL, fips_code char(5))");
        jdbc.execute("CREATE TABLE properties (id bigint PRIMARY KEY, county_id bigint REFERENCES counties(id), "
                + "dor_code varchar(255), building_heated_area numeric(38,2))");
        jdbc.execute("CREATE TABLE addresses (id bigserial PRIMARY KEY, property_id bigint UNIQUE REFERENCES "
                + "properties(id), zip varchar(255))");
        jdbc.execute("CREATE TABLE sales (id bigserial PRIMARY KEY, property_id bigint REFERENCES properties(id), "
                + "sale_date date, sale_price numeric(38,2), qualified_flag varchar(255), "
                + "qualification_description varchar(255), instrument_number varchar(255), "
                + "official_record_book varchar(255), official_record_page varchar(255))");
        jdbc.execute("INSERT INTO states VALUES (1, 'FL', 'Florida')");
        jdbc.execute("INSERT INTO counties VALUES (10, 1, 'Miami-Dade', '12086'), (11, 1, 'Broward', '12011')");
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V48__add_market_evidence_observations.sql")));

        property(1, 10, "0101", "1500", "33139-0000");
        property(2, 10, "0407", "800", "33139");
        property(3, 10, "0101", "2000", "33139");
        property(4, 10, "1100", "3000", "33139");
        property(5, 10, "0101", "1200", "33139");
        property(6, 10, "0000", null, "33139");
        property(7, 11, "01-01", "1800", "33009");
        property(8, 10, "0101", "100", null);

        sale(1, "2025-10-05", "500000", "Q", "Qual by exam of deed", "A1", null, null);
        sale(2, "2025-10-06", "300000", "Q", "Qual by exam of deed", null, null, null);
        sale(3, "2025-10-07", "700000", "01", null, null, null, null);
        sale(3, "2025-10-07", "700000", "01", null, null, null, null);          // repeated row
        sale(4, "2025-10-08", "900000", "Q", null, null, null, null);           // commercial
        sale(5, "2025-10-09", "400000", "Q", null, null, "100", "5");           // one deed, two parcels
        sale(6, "2025-10-09", "400000", "Q", null, null, "100", "5");
        sale(1, "2025-10-10", "100", "U", null, null, null, null);              // unqualified
        sale(2, "2025-10-11", "5000", "Q", null, null, null, null);             // under the floor
        sale(3, "2025-10-12", "650000", "Q", "Qual on DOS, multi-parcel sale", null, null, null);
        sale(1, "2025-10-13", "450000", " ", null, null, null, null);           // blank code
        sale(2, "2025-10-14", "350000", "ZZ", null, null, null, null);          // unmapped code
        sale(8, "2025-10-15", "250000", "Q", null, null, null, null);           // no address, tiny area
        sale(7, "2025-10-16", "600000", "Q", null, null, null, null);           // Broward
        sale(1, "2025-11-03", "520000", "Q", null, null, null, null);
        sale(1, "2099-01-01", "500000", "Q", null, null, null, null);           // after the run date
        sale(1, "1850-01-01", "500000", "Q", null, null, null, null);           // before 1900
        sale(2, "2025-09-30", "300000", "Q", null, null, null, null);           // outside the months

        // rows of an earlier run: December (no qualified sale any more) is replaced, September is outside the run;
        // another provider's October row is never touched
        observation("COUNTY_APPRAISER_SALES", "33139", DEC, 9);
        observation("COUNTY_APPRAISER_SALES", "33139", LocalDate.of(2025, 9, 1), 8);
        observation("OTHER_PROVIDER", "33139", OCT, 7);
    }

    @AfterAll
    static void cleanup() {
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    private static void property(long id, long countyId, String dorCode, String heatedArea, String zip) {
        jdbc.update("INSERT INTO properties VALUES (?, ?, ?, ?)", id, countyId, dorCode,
                heatedArea == null ? null : new BigDecimal(heatedArea));
        if (zip != null) jdbc.update("INSERT INTO addresses (property_id, zip) VALUES (?, ?)", id, zip);
    }

    private static void sale(long propertyId, String date, String price, String flag, String description,
            String instrument, String book, String page) {
        jdbc.update("INSERT INTO sales (property_id, sale_date, sale_price, qualified_flag, qualification_description, "
                + "instrument_number, official_record_book, official_record_page) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                propertyId, LocalDate.parse(date), new BigDecimal(price), flag, description, instrument, book, page);
    }

    private static void observation(String source, String zip, LocalDate month, int sales) {
        jdbc.update("""
                INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code,
                    period_start, period_end, sale_count, median_sale_price, imported_at, created_at, updated_at)
                VALUES ('SALE', ?, 'ZIP', ?, ?, ?, ?, 100000, now(), now(), now())""",
                source, zip, month, month.plusMonths(1).minusDays(1), sales);
    }

    /** Reads October to December 2025 and replaces their rows, as one chunk of the job does. */
    private static RecordedSaleStatistics run(String jobId) {
        RecordedSaleStatistics statistics = new RecordedSaleStatistics(MAPPING, RUN, RecordedSaleRules.DEFAULT_PRICE_FLOOR);
        transaction.executeWithoutResult(status -> repository.streamSales(OCT, DEC.plusMonths(1).minusDays(1),
                RecordedSaleRules.EARLIEST_SALE, RUN, MAPPING.qualifiedCodes(), statistics));
        List<RecordedSaleMonth> months = statistics.months();
        transaction.executeWithoutResult(status -> repository.replaceMonths(OCT, DEC, months, "sales table, test",
                RUN, jobId, Instant.parse("2026-12-06T12:00:00Z")));
        return statistics;
    }

    private static Map<String, Object> row(String level, String code, LocalDate month) {
        return jdbc.queryForMap("SELECT * FROM market_evidence_observations WHERE source = 'COUNTY_APPRAISER_SALES' "
                + "AND geography_level = ? AND geography_code = ? AND period_start = ?", level, code, month);
    }

    private static int count(String where) {
        return jdbc.queryForObject("SELECT count(*) FROM market_evidence_observations WHERE " + where, Integer.class);
    }

    @Test
    @Order(1)
    @DisplayName("Each excluded sale is counted once under its rule; the qualified ones make the monthly rows")
    void exclusionsAndRows() {
        RecordedSaleStatistics statistics = run("job-1");

        assertEquals(17, statistics.read());
        assertEquals(6, statistics.qualified());
        assertEquals(Map.of(RecordedSaleExclusion.DUPLICATE_RECORD, 1, RecordedSaleExclusion.INVALID_DATE, 2,
                RecordedSaleExclusion.BLANK_CODE, 1, RecordedSaleExclusion.UNMAPPED_CODE, 1,
                RecordedSaleExclusion.EXCLUDED_CODE, 1, RecordedSaleExclusion.MULTI_PARCEL_CODE, 1,
                RecordedSaleExclusion.MULTI_PARCEL_DEED, 2, RecordedSaleExclusion.PRICE_BELOW_FLOOR, 1,
                RecordedSaleExclusion.NOT_RESIDENTIAL, 1), statistics.exclusions());
        assertEquals(Map.of("12086 ZZ", 1), statistics.unmappedCodes());
        assertEquals(1, statistics.withoutZip());
        assertEquals(1, statistics.withoutPricePerSqft());

        Map<String, Object> zip = row("ZIP", "33139", OCT);
        assertEquals(3, zip.get("sale_count"));
        assertEquals(0, new BigDecimal("500000").compareTo((BigDecimal) zip.get("median_sale_price")));
        assertEquals(0, new BigDecimal("500000").compareTo((BigDecimal) zip.get("average_sale_price")));
        // 333.33, 375.00 (condo), 350.00
        assertEquals(0, new BigDecimal("350.00").compareTo((BigDecimal) zip.get("median_sale_price_per_sqft")));
        assertEquals(10L, zip.get("county_id"));
        assertEquals(1L, zip.get("state_id"));
        assertNull(zip.get("geography_name"));
        assertEquals(LocalDate.of(2025, 10, 31), ((java.sql.Date) zip.get("period_end")).toLocalDate());
        assertEquals("ACTUAL", zip.get("observation_kind"));
        assertEquals("SALE", zip.get("evidence_type"));
        assertEquals("USD", zip.get("currency"));
        assertEquals("sales table, test", zip.get("source_dataset"));
        assertEquals(RUN, ((java.sql.Date) zip.get("source_release_date")).toLocalDate());
        assertEquals("job-1", zip.get("import_job_id"));

        Map<String, Object> county = row("COUNTY", "12086", OCT);
        assertEquals(4, county.get("sale_count"), "the sale without an address counts in its county");
        assertEquals(0, new BigDecimal("400000").compareTo((BigDecimal) county.get("median_sale_price")));
        assertEquals(0, new BigDecimal("437500").compareTo((BigDecimal) county.get("average_sale_price")));
        assertEquals(0, new BigDecimal("350.00").compareTo((BigDecimal) county.get("median_sale_price_per_sqft")));
        assertEquals("Miami-Dade", county.get("geography_name"));
        assertEquals(11L, row("ZIP", "33009", OCT).get("county_id"));
        assertEquals(1, row("COUNTY", "12011", OCT).get("sale_count"));
        assertEquals(1, row("ZIP", "33139", NOV).get("sale_count"));
        assertEquals(7, count("source = 'COUNTY_APPRAISER_SALES'"),
                "33139 and 33009, Miami-Dade and Broward in October, 33139 and Miami-Dade in November, September");
        assertEquals(0, count("source = 'COUNTY_APPRAISER_SALES' AND period_start = '2025-12-01'"),
                "December had no qualified sale: its old row is gone");
        assertEquals(1, count("source = 'COUNTY_APPRAISER_SALES' AND period_start = '2025-09-01' AND sale_count = 8"));
        assertEquals(1, count("source = 'OTHER_PROVIDER' AND sale_count = 7"));
        assertEquals(0, count("source = 'COUNTY_APPRAISER_SALES' AND geography_level = 'STATE'"));
    }

    @Test
    @Order(2)
    @DisplayName("A re-run replaces the months: the same rows once, and a sale gone since is gone from them")
    void rerunReplaces() {
        run("job-2");
        assertEquals(7, count("source = 'COUNTY_APPRAISER_SALES'"));
        assertEquals(6, count("source = 'COUNTY_APPRAISER_SALES' AND import_job_id = 'job-2'"));

        jdbc.update("DELETE FROM sales WHERE property_id = 7");
        run("job-3");
        assertEquals(0, count("source = 'COUNTY_APPRAISER_SALES' AND geography_code IN ('12011', '33009')"));
        assertEquals(4, count("source = 'COUNTY_APPRAISER_SALES' AND import_job_id = 'job-3'"));
    }

    @Test
    @Order(3)
    @DisplayName("The SCRUM-135 recorded-sales indicators read the rows as monthly actual sales of this source")
    void liquidityIndicatorsReadTheRows() {
        List<MarketEvidenceObservation> rows = jdbc.query("""
                SELECT * FROM market_evidence_observations
                WHERE geography_level = 'ZIP' AND geography_code = '33139' AND period_start >= ? AND period_end <= ?
                ORDER BY period_start, source""", (rs, i) -> {
                    MarketEvidenceObservation o = new MarketEvidenceObservation();
                    o.setId(rs.getLong("id"));
                    o.setSource(rs.getString("source"));
                    o.setEvidenceType(MarketEvidenceType.valueOf(rs.getString("evidence_type")));
                    o.setGeographyLevel(MarketGeographyLevel.valueOf(rs.getString("geography_level")));
                    o.setGeographyCode(rs.getString("geography_code"));
                    o.setPeriodStart(rs.getDate("period_start").toLocalDate());
                    o.setPeriodEnd(rs.getDate("period_end").toLocalDate());
                    o.setObservationKind(MarketObservationKind.valueOf(rs.getString("observation_kind")));
                    o.setSaleCount(rs.getObject("sale_count", Integer.class));
                    o.setMedianSalePrice(rs.getBigDecimal("median_sale_price"));
                    return o;
                }, OCT, NOV.plusMonths(1).minusDays(1));
        MarketEvidenceObservationRepository observations = mock(MarketEvidenceObservationRepository.class);
        when(observations.findInPeriod(MarketGeographyLevel.ZIP, "33139", OCT, NOV.plusMonths(1).minusDays(1)))
                .thenReturn(rows);
        var economicIndicators = mock(EconomicIndicatorJdbcRepository.class);
        when(economicIndicators.findObservations(anyString(), anyString(), anyBoolean(), any(), any()))
                .thenReturn(List.of());
        MarketInventoryDemandServiceImpl service = new MarketInventoryDemandServiceImpl(observations,
                economicIndicators, mock(ReferenceDataScopeService.class));

        MarketInventoryDemandDTO demand = service.getInventoryDemand(MarketGeographyLevel.ZIP, "33139", OCT,
                NOV.plusMonths(1).minusDays(1), "COUNTY_APPRAISER_SALES");

        assertEquals("COUNTY_APPRAISER_SALES", demand.getSource());
        IndicatorDTO newest = indicator(demand, "RECORDED_SALES");
        assertEquals(0, BigDecimal.ONE.compareTo(newest.getValue()), "November has one qualified sale");
        assertEquals(NOV, newest.getPeriodStart());
        IndicatorDTO total = indicator(demand, "RECORDED_SALES_TOTAL");
        assertEquals(2, total.getObservations(), "October and November");
        assertEquals(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA, total.getStatus());
        assertEquals("2 months of recorded sales, at least 3 are needed", total.getStatusReason());
        assertTrue(demand.getOtherSources().contains("OTHER_PROVIDER"));
    }

    private static IndicatorDTO indicator(MarketInventoryDemandDTO demand, String code) {
        return demand.getDemand().stream().filter(i -> i.getCode().equals(code)).findFirst().orElseThrow();
    }
}
