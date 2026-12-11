package com.geointelli.ai.property.service.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.MetricValueDTO;
import com.geointelli.ai.property.service.repository.HeatmapReader.CountyRow;
import com.geointelli.ai.property.service.repository.HeatmapReader.CountySaleMonth;
import com.geointelli.ai.property.service.repository.HeatmapReader.ListingMonth;
import com.geointelli.ai.property.service.repository.HeatmapReader.RentObservation;
import com.geointelli.ai.property.service.repository.HeatmapReader.SaleWindow;
import com.geointelli.ai.property.service.repository.HeatmapReader.SourceCoverage;
import com.geointelli.ai.property.service.repository.HeatmapReader.ZipArea;
import com.geointelli.ai.property.service.service.MapHeatmapService;
import com.geointelli.ai.property.service.service.impl.MapHeatmapServiceImpl;

/**
 * Opt-in checks of the ZIP heatmap SQL of SCRUM-215 ({@link JdbcHeatmapReader}) on a real PostgreSQL + PostGIS
 * database, with the tables of migrations V48 (market evidence), V60 (rent evidence) and V62 (ZIP areas) created from
 * the migration files. Same rules as BoundaryLayerDatabaseTest: a schema of its own on a dedicated local test database
 * whose name ends with _test, dropped afterwards; never the application's database.
 * Fixture: three Miami-Dade ZIP areas (one shared with Broward), one Broward-only ZIP, and market and rent rows that
 * the rules must keep or leave out (estimates, a weekly figure, a recorded-sales row, one bedroom size, annual
 * amounts, a row without median rent, monthly rents over a year or a window not starting on the first of a month),
 * plus a listing month without an active listing count, a thin rent sample and a rent 13 months before the price.
 * SCRUM-221: 3-month sale rows of two sources (one window not starting on the first of a month, one Broward-only ZIP)
 * and the 1-month county rows that tell whether a month is complete.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class MapHeatmapDatabaseTest {

    private static final String SCHEMA = "heatmap_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIAMI_DADE = "12086";
    private static final LocalDate SEP_2025 = LocalDate.of(2025, 9, 1);
    private static final LocalDate OCT_2025 = LocalDate.of(2025, 10, 1);
    private static final LocalDate JAN_2026 = LocalDate.of(2026, 1, 1);
    private static final LocalDate DEC_2026_END = LocalDate.of(2026, 12, 31);
    private static final LocalDate SEP_2026 = LocalDate.of(2026, 9, 1);
    private static final LocalDate OCT_2026 = LocalDate.of(2026, 10, 1);
    private static final LocalDate NOV_2026 = LocalDate.of(2026, 11, 1);
    private static final LocalDate MAY_2026 = LocalDate.of(2026, 5, 1);
    private static final LocalDate JUN_2026 = LocalDate.of(2026, 6, 1);
    private static final LocalDate JUL_2026_END = LocalDate.of(2026, 7, 31);
    private static final LocalDate AUG_2026_END = LocalDate.of(2026, 8, 31);
    private static final String SALES_3M = JdbcRecordedSaleRepository.WINDOW_SOURCE;

    private static JdbcTemplate jdbc;
    private static JdbcHeatmapReader reader;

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
        // PostGIS lives in public.
        dataSource.setCurrentSchema(SCHEMA + ",public");
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
        }
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE states (id bigint PRIMARY KEY, code varchar(2) NOT NULL, name varchar(100) NOT NULL)");
        jdbc.execute("CREATE TABLE counties (id bigint PRIMARY KEY, state_id bigint NOT NULL REFERENCES states(id), "
                + "name varchar(100) NOT NULL, fips_code char(5))");
        jdbc.execute("INSERT INTO states VALUES (1, 'FL', 'Florida')");
        jdbc.execute("INSERT INTO counties VALUES (10, 1, 'Miami-Dade', '12086'), (11, 1, 'Broward', '12011')");
        for (String migration : List.of("V48__add_market_evidence_observations.sql",
                "V60__add_rent_evidence_observations.sql", "V62__add_zcta_boundaries.sql")) {
            jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/" + migration)));
        }
        reader = new JdbcHeatmapReader(jdbc, new ObjectMapper());

        zip("33130", "{12086}", -80.21, 25.76, -80.19, 25.78);
        zip("33139", "{12086}", -80.15, 25.76, -80.12, 25.80);
        zip("33023", "{12011,12086}", -80.24, 25.96, -80.20, 26.00);
        zip("33009", "{12011}", -80.16, 25.97, -80.11, 26.00);

        // PROV_A: 33130 with a year-earlier month; 33139 with too few listings, a newer estimate and a weekly figure
        listing("PROV_A", "33130", OCT_2025, end(OCT_2025), "ACTUAL", 80, "400000", "350");
        listing("PROV_A", "33130", SEP_2026, end(SEP_2026), "ACTUAL", 90, "420000", "380");
        listing("PROV_A", "33130", OCT_2026, end(OCT_2026), "ACTUAL", 100, "450000", "400");
        listing("PROV_A", "33139", OCT_2026, end(OCT_2026), "ACTUAL", 5, "900000", "800");
        listing("PROV_A", "33139", NOV_2026, end(NOV_2026), "ESTIMATE", 60, "950000", "820");
        listing("PROV_A", "33139", NOV_2026, NOV_2026.plusDays(6), "ACTUAL", 70, "990000", "830");
        listing("PROV_A", "33009", OCT_2026, end(OCT_2026), "ACTUAL", 40, "700000", "500");
        // 33023: no active listing count, so the provider's figures are taken as is
        listing("PROV_A", "33023", OCT_2026, end(OCT_2026), "ACTUAL", null, "600000", "450");
        // PROV_B: one Miami-Dade ZIP and one Broward-only ZIP; PROV_C: estimates only
        listing("PROV_B", "33130", OCT_2026, end(OCT_2026), "ACTUAL", 95, "455000", "405");
        listing("PROV_B", "33009", OCT_2026, end(OCT_2026), "ACTUAL", 45, "710000", "505");
        listing("PROV_C", "33130", OCT_2026, end(OCT_2026), "ESTIMATE", 99, "460000", "410");
        jdbc.update("""
                INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code,
                    period_start, period_end, sale_count, median_sale_price, imported_at, created_at, updated_at)
                VALUES ('SALE', 'PROV_S', 'ZIP', '33139', ?, ?, 30, 880000, now(), now(), now())""",
                OCT_2026, end(OCT_2026));

        // SCRUM-221: 3-month windows May-July and June-August 2026; 33009 is in Broward only
        sale(SALES_3M, "ZIP", "33130", MAY_2026, JUL_2026_END, 40, "500000", "350");
        sale(SALES_3M, "ZIP", "33139", MAY_2026, JUL_2026_END, 12, "880000", null);
        sale(SALES_3M, "ZIP", "33130", JUN_2026, AUG_2026_END, 41, "505000", "355");
        sale(SALES_3M, "ZIP", "33009", MAY_2026, JUL_2026_END, 50, "700000", "450");
        sale(SALES_3M, "COUNTY", MIAMI_DADE, MAY_2026, JUL_2026_END, 195, "520000", "360");
        sale("OTHER_3M", "ZIP", "33130", MAY_2026, JUL_2026_END, 30, "490000", "340");
        // three months that do not start on the first of a month: not a window
        sale("OTHER_3M", "ZIP", "33139", MAY_2026.plusDays(14), AUG_2026_END.minusDays(17), 30, "870000", null);
        // the monthly county series: August is short (5 sales against 60-70)
        sale(JdbcRecordedSaleRepository.SOURCE, "COUNTY", MIAMI_DADE, MAY_2026, end(MAY_2026), 60, "510000", "350");
        sale(JdbcRecordedSaleRepository.SOURCE, "COUNTY", MIAMI_DADE, JUN_2026, end(JUN_2026), 70, "515000", "355");
        sale(JdbcRecordedSaleRepository.SOURCE, "COUNTY", MIAMI_DADE, LocalDate.of(2026, 7, 1), JUL_2026_END, 65,
                "520000", "360");
        sale(JdbcRecordedSaleRepository.SOURCE, "COUNTY", MIAMI_DADE, LocalDate.of(2026, 8, 1), AUG_2026_END, 5,
                "530000", "365");
        sale(JdbcRecordedSaleRepository.SOURCE, "COUNTY", "12011", LocalDate.of(2026, 8, 1), AUG_2026_END, 90,
                "450000", "300");

        // RENT_X ASKING: three ZIPs, with rows of one bedroom size, annual amounts and other periods to leave out
        rent("RENT_X", "ASKING", "33130", SEP_2026, end(SEP_2026), "ACTUAL", "MONTHLY", null, "2000", 30);
        rent("RENT_X", "ASKING", "33130", OCT_2026, end(OCT_2026), "ACTUAL", "MONTHLY", null, "2100", 25);
        rent("RENT_X", "ASKING", "33130", NOV_2026, end(NOV_2026), "ACTUAL", "ANNUAL", null, "26000", 25);
        rent("RENT_X", "ASKING", "33130", JAN_2026, DEC_2026_END, "ACTUAL", "MONTHLY", null, "2400", 300);
        // 33139: a thin sample; the newer window starting mid-month is not a calendar month
        rent("RENT_X", "ASKING", "33139", OCT_2026, end(OCT_2026), "ACTUAL", "MONTHLY", null, "3500", 6);
        rent("RENT_X", "ASKING", "33139", NOV_2026, end(NOV_2026), "ACTUAL", "MONTHLY", 2, "5000", 40);
        rent("RENT_X", "ASKING", "33139", NOV_2026.plusDays(14), DEC_2026_END.minusDays(17), "ACTUAL", "MONTHLY",
                null, "3900", 40);
        // 33023: the newest rent is 13 months older than the newest listing month
        rent("RENT_X", "ASKING", "33023", SEP_2025, end(SEP_2025), "ACTUAL", "MONTHLY", null, "2600", 30);
        // RENT_Y ACHIEVED and RENT_Z ASKING: one ZIP each (a yearly window of RENT_Y does not count);
        // ACS: a survey estimate over five years, never read
        rent("RENT_Y", "ACHIEVED", "33130", OCT_2026, end(OCT_2026), "ACTUAL", "MONTHLY", null, "1900", null);
        rent("RENT_Y", "ACHIEVED", "33139", JAN_2026, DEC_2026_END, "ACTUAL", "MONTHLY", null, "2800", null);
        rent("RENT_Z", "ASKING", "33139", OCT_2026, end(OCT_2026), "ACTUAL", "MONTHLY", null, "3400", null);
        rent("ACS", "ACHIEVED", "33130", LocalDate.of(2020, 1, 1), LocalDate.of(2024, 12, 31), "ESTIMATE", "MONTHLY",
                null, "1700", 900);
        jdbc.update("""
                INSERT INTO rent_evidence_observations (evidence_type, source, geography_level, geography_code,
                    period_start, period_end, rent_period, average_rent, imported_at, created_at, updated_at)
                VALUES ('ASKING', 'RENT_X', 'ZIP', '33023', ?, ?, 'MONTHLY', 2300, now(), now(), now())""",
                OCT_2026, end(OCT_2026));
    }

    @AfterAll
    static void cleanup() {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    private static LocalDate end(LocalDate monthStart) {
        return monthStart.plusMonths(1).minusDays(1);
    }

    private static void zip(String zcta, String counties, double minLng, double minLat, double maxLng, double maxLat) {
        jdbc.update("""
                INSERT INTO zcta_boundaries (zcta, state_fips, state_code, county_fips5s, land_area_m2, water_area_m2,
                    geom, source, source_url, vintage, source_file)
                VALUES (?, '12', 'FL', CAST(? AS varchar(5)[]), 1000000, 0,
                    ST_Multi(ST_MakeEnvelope(?, ?, ?, ?, 4326)), 'Census', 'https://www2.census.gov/', '2020',
                    'zcta_12.csv')""", zcta, counties, minLng, minLat, maxLng, maxLat);
    }

    private static void listing(String source, String zcta, LocalDate start, LocalDate end, String kind,
                                Integer active, String price, String perSqft) {
        jdbc.update("""
                INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code,
                    period_start, period_end, observation_kind, active_listing_count, median_asking_price,
                    median_asking_price_per_sqft, imported_at, created_at, updated_at)
                VALUES ('ASKING', ?, 'ZIP', ?, ?, ?, ?, ?, ?, ?, now(), now(), now())""",
                source, zcta, start, end, kind, active, new BigDecimal(price), new BigDecimal(perSqft));
    }

    private static void sale(String source, String level, String code, LocalDate start, LocalDate end, int count,
                             String median, String perSqft) {
        jdbc.update("""
                INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code,
                    period_start, period_end, sale_count, median_sale_price, median_sale_price_per_sqft, imported_at,
                    created_at, updated_at)
                VALUES ('SALE', ?, ?, ?, ?, ?, ?, ?, ?, now(), now(), now())""",
                source, level, code, start, end, count, new BigDecimal(median),
                perSqft == null ? null : new BigDecimal(perSqft));
    }

    private static void rent(String source, String type, String zcta, LocalDate start, LocalDate end, String kind,
                             String rentPeriod, Integer bedrooms, String median, Integer sampleCount) {
        jdbc.update("""
                INSERT INTO rent_evidence_observations (evidence_type, source, geography_level, geography_code,
                    period_start, period_end, observation_kind, rent_period, bedrooms, median_rent, sample_count,
                    imported_at, created_at, updated_at)
                VALUES (?, ?, 'ZIP', ?, ?, ?, ?, ?, ?, ?, ?, now(), now(), now())""",
                type, source, zcta, start, end, kind, rentPeriod, bedrooms, new BigDecimal(median), sampleCount);
    }

    private static <T> Map<String, T> byZip(List<T> rows, Function<T, String> zip) {
        return rows.stream().collect(Collectors.toMap(zip, row -> row));
    }

    @Test
    @DisplayName("County lookup by FIPS code with its state; tables found on the search path")
    void countyAndTables() {
        assertThat(reader.county(MIAMI_DADE)).contains(new CountyRow(MIAMI_DADE, "Miami-Dade", "FL"));
        assertThat(reader.county("99999")).isEmpty();
        assertThat(reader.hasTable(HeatmapReader.ZCTA_TABLE)).isTrue();
        assertThat(reader.hasTable(HeatmapReader.MARKET_TABLE)).isTrue();
        assertThat(reader.hasTable("no_such_table")).isFalse();
    }

    @Test
    @DisplayName("ZIP areas of the county, by code, a shared ZIP included; MultiPolygon outlines and a label inside")
    void zipAreas() {
        List<ZipArea> zips = reader.zipAreas(MIAMI_DADE, MapHeatmapService.OUTLINE_TOLERANCE_DEGREES);

        assertThat(zips).extracting(ZipArea::zcta).containsExactly("33023", "33130", "33139");
        ZipArea zip = zips.get(1);
        assertThat(zip.landAreaM2()).isEqualTo(1_000_000L);
        assertThat(zip.geometry().getType()).isEqualTo("MultiPolygon");
        assertThat(zip.labelPoint().getType()).isEqualTo("Point");
        List<?> label = (List<?>) zip.labelPoint().getCoordinates();
        assertThat(((Number) label.get(0)).doubleValue()).isBetween(-80.21, -80.19);
        assertThat(((Number) label.get(1)).doubleValue()).isBetween(25.76, 25.78);
    }

    @Test
    @DisplayName("Listing providers: ACTUAL calendar-month ASKING rows of the county's ZIPs, the widest first")
    void listingSources() {
        assertThat(reader.listingSources(MIAMI_DADE)).containsExactly(new SourceCoverage("PROV_A", null, 3),
                new SourceCoverage("PROV_B", null, 1));
    }

    @Test
    @DisplayName("Newest month per ZIP with the month a year earlier; estimates and weekly figures never read")
    void newestListingMonths() {
        Map<String, ListingMonth> months = byZip(reader.newestListingMonths(MIAMI_DADE, "PROV_A"), ListingMonth::zcta);

        assertThat(months).containsOnlyKeys("33023", "33130", "33139");
        assertThat(months.get("33023").activeListings()).isNull();
        assertThat(months.get("33130")).isEqualTo(new ListingMonth("33130", OCT_2026, end(OCT_2026), 100,
                new BigDecimal("450000.00"), new BigDecimal("400.00"), OCT_2025, end(OCT_2025), 80,
                new BigDecimal("400000.00")));
        ListingMonth newest = months.get("33139");
        assertThat(newest.periodStart()).isEqualTo(OCT_2026);
        assertThat(newest.activeListings()).isEqualTo(5);
        assertThat(newest.previousPeriodStart()).isNull();
    }

    @Test
    @DisplayName("Rent providers and newest rents: ACTUAL monthly amounts of all sizes over one calendar month only")
    void rents() {
        // equal coverage: ASKING before ACHIEVED, then by code
        assertThat(reader.rentSources(MIAMI_DADE)).containsExactly(new SourceCoverage("RENT_X", "ASKING", 3),
                new SourceCoverage("RENT_Z", "ASKING", 1), new SourceCoverage("RENT_Y", "ACHIEVED", 1));

        Map<String, RentObservation> rents = byZip(reader.newestRents(MIAMI_DADE, "RENT_X", "ASKING"),
                RentObservation::zcta);
        assertThat(rents).containsOnlyKeys("33023", "33130", "33139");
        // not the yearly window ending in December
        assertThat(rents.get("33130")).isEqualTo(new RentObservation("33130", OCT_2026, end(OCT_2026),
                new BigDecimal("2100.00"), 25));
        // not the window starting on 15 November
        assertThat(rents.get("33139")).isEqualTo(new RentObservation("33139", OCT_2026, end(OCT_2026),
                new BigDecimal("3500.00"), 6));
        assertThat(rents.get("33023").periodStart()).isEqualTo(SEP_2025);
    }

    @Test
    @DisplayName("Whole heatmap over the real SQL: values, statuses and legend of the county's ZIPs")
    void heatmap() {
        MapHeatmapDTO heatmap = new MapHeatmapServiceImpl(reader).getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getCount()).isEqualTo(3);
        assertThat(heatmap.getSources().getMarket()).isEqualTo("PROV_A");
        assertThat(heatmap.getSources().getOtherMarketSources()).containsExactly("PROV_B");
        assertThat(heatmap.getSources().getRent()).isEqualTo("RENT_X");
        assertThat(heatmap.getSources().getOtherRentSources()).containsExactly("RENT_Y (ACHIEVED)", "RENT_Z (ASKING)");
        Map<String, Map<String, MetricValueDTO>> zips = heatmap.getFeatures().stream()
                .collect(Collectors.toMap(MapHeatmapDTO.ZipFeatureDTO::getZcta, MapHeatmapDTO.ZipFeatureDTO::getMetrics));

        assertThat(zips.get("33130").get("price").getValue()).isEqualByComparingTo("450000");
        // (450000 - 400000) x 100 / 400000 = 12.5
        assertThat(zips.get("33130").get("priceChange12m").getValue()).isEqualByComparingTo("12.5");
        // 2100 x 12 x 100 / 450000 = 5.60
        assertThat(zips.get("33130").get("grossYield").getValue()).isEqualByComparingTo("5.60");
        assertThat(zips.get("33130").get("rent").getSampleSize()).isEqualTo(25);

        // 5 active listings and a rent behind 6 units: both INSUFFICIENT_DATA, the yield names the rent first
        assertThat(zips.get("33139").get("price").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(zips.get("33139").get("rent").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(zips.get("33139").get("rent").getStatusReason())
                .isEqualTo("6 listings, leases or survey units behind the median rent of 2026-10, at least 10 are needed");
        assertThat(zips.get("33139").get("grossYield").getStatusReason()).startsWith("Needs the median rent: 6 ");

        // no active listing count: the price stands; the rent of 2025-09 is too old for a yield with 2026-10
        assertThat(zips.get("33023").get("price").getValue()).isEqualByComparingTo("600000");
        assertThat(zips.get("33023").get("price").getSampleSize()).isNull();
        assertThat(zips.get("33023").get("activeListings").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
        assertThat(zips.get("33023").get("rent").getValue()).isEqualByComparingTo("2600");
        MetricValueDTO staleYield = zips.get("33023").get("grossYield");
        assertThat(staleYield.getStatus()).isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        assertThat(staleYield.getStatusReason()).isEqualTo("The newest rent (2025-09) and the newest asking price "
                + "(2026-10) are 13 months apart, at most 12 are allowed");

        assertThat(heatmap.getLegend().get("price").getMin()).isEqualByComparingTo("450000");
        assertThat(heatmap.getLegend().get("price").getMax()).isEqualByComparingTo("600000");
        assertThat(heatmap.getLegend().get("rent").getMin()).isEqualByComparingTo("2100");
        assertThat(heatmap.getLegend().get("rent").getMax()).isEqualByComparingTo("2600");
        assertThat(heatmap.getLegend().get("grossYield").getAvailable()).isEqualTo(1);
        assertThat(heatmap.getMessage()).isNull();
    }

    @Test
    @DisplayName("SCRUM-221: 3-month sale rows of the county's ZIPs, window ends, monthly county counts")
    void sales() {
        // the 1-month PROV_S row and the window starting on 15 May are not 3-month windows
        assertThat(reader.saleSources(MIAMI_DADE)).containsExactly(new SourceCoverage(SALES_3M, null, 2),
                new SourceCoverage("OTHER_3M", null, 1));
        assertThat(reader.saleWindowEnds(MIAMI_DADE, SALES_3M)).containsExactly(AUG_2026_END, JUL_2026_END);
        // 1-month rows only, oldest first, Miami-Dade only
        assertThat(reader.countySaleMonths(MIAMI_DADE, JdbcRecordedSaleRepository.SOURCE)).containsExactly(
                new CountySaleMonth(MAY_2026, 60), new CountySaleMonth(JUN_2026, 70),
                new CountySaleMonth(LocalDate.of(2026, 7, 1), 65), new CountySaleMonth(LocalDate.of(2026, 8, 1), 5));
        assertThat(reader.countySaleMonths(MIAMI_DADE, SALES_3M)).isEmpty();
        // the county's ZIPs only, by code
        assertThat(reader.saleWindows(MIAMI_DADE, SALES_3M, JUL_2026_END)).containsExactly(
                new SaleWindow("33130", MAY_2026, JUL_2026_END, 40, new BigDecimal("500000.00"),
                        new BigDecimal("350.00")),
                new SaleWindow("33139", MAY_2026, JUL_2026_END, 12, new BigDecimal("880000.00"), null));
    }

    @Test
    @DisplayName("SCRUM-221: whole heatmap over the real SQL: the short August is skipped, the window is May-July")
    void saleHeatmap() {
        MapHeatmapDTO heatmap = new MapHeatmapServiceImpl(reader).getHeatmap(MIAMI_DADE, null);

        assertThat(heatmap.getSources().getSale()).isEqualTo(SALES_3M);
        assertThat(heatmap.getSources().getSaleZips()).isEqualTo(2);
        assertThat(heatmap.getSources().getOtherSaleSources()).containsExactly("OTHER_3M");
        assertThat(heatmap.getSources().getSaleWindowStart()).isEqualTo(MAY_2026);
        assertThat(heatmap.getSources().getSaleWindowEnd()).isEqualTo(JUL_2026_END);
        Map<String, Map<String, MetricValueDTO>> zips = heatmap.getFeatures().stream()
                .collect(Collectors.toMap(MapHeatmapDTO.ZipFeatureDTO::getZcta, MapHeatmapDTO.ZipFeatureDTO::getMetrics));
        assertThat(zips.get("33130").get("salePrice").getValue()).isEqualByComparingTo("500000");
        assertThat(zips.get("33130").get("homesSold").getValue()).isEqualByComparingTo("40");
        assertThat(zips.get("33139").get("salePricePerSqft").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
        assertThat(zips.get("33023").get("salePrice").getStatus()).isEqualTo(MapHeatmapDTO.STATUS_NO_DATA);
        // no window one year earlier
        assertThat(zips.get("33130").get("salePriceChange12m").getStatus())
                .isEqualTo(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
    }
}
