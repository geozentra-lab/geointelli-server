package com.geointelli.ai.property.service.repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

/**
 * Reads the recorded sales of a range of months and replaces the monthly sale prices computed from them (SCRUM-220,
 * source {@value #SOURCE} of {@code market_evidence_observations}).
 *
 * <p>The read joins each sale to its parcel ({@code properties} primary key), county and address
 * ({@code addresses.property_id}, unique) and marks, with window functions over the same months, the deeds recorded
 * on several of our parcels and the repeated rows of one parcel. There is no index on {@code sales(sale_date)}: the
 * planner reads the dates from {@code idx_comparable_sales_instrument_date} (see docs/recorded-sale-prices.md).
 * Rows are streamed (fetch size {@value #FETCH_SIZE}), so the caller must hold a transaction.
 */
@Repository
public class JdbcRecordedSaleRepository {

    /** Source of the rows this job writes. */
    public static final String SOURCE = "COUNTY_APPRAISER_SALES";
    /** Source of the 3-month rows (SCRUM-221): own code, so the monthly series keeps one row per month. */
    public static final String WINDOW_SOURCE = "COUNTY_APPRAISER_SALES_3M";
    /** Calendar months covered by a window row: the row's month and the 2 before it. */
    public static final int WINDOW_MONTHS = 3;
    static final int FETCH_SIZE = 10_000;
    private static final int BATCH_SIZE = 1_000;

    /**
     * Sales of the months, plus, when {@code %s} is the invalid-date condition, every sale dated before 1900 or after
     * the run date. Same deed: same county, date and price, and the same instrument number, or the same book and page
     * (blank and 0 mean none), on more than one parcel, as the comparable sales rule (ComparableCandidateRepository)
     * with the price added.
     */
    private static final String SALES = """
            WITH raw AS (
                SELECT s.id, s.property_id, s.sale_date, s.sale_price,
                       NULLIF(BTRIM(s.qualified_flag), '') AS code,
                       CASE WHEN BTRIM(s.qualified_flag) = ANY (?) THEN s.qualification_description END AS description,
                       p.county_id, c.fips_code, p.dor_code, p.building_heated_area, a.zip,
                       NULLIF(NULLIF(BTRIM(s.instrument_number), ''), '0') AS instrument,
                       NULLIF(NULLIF(BTRIM(s.official_record_book), ''), '0') AS book,
                       NULLIF(NULLIF(BTRIM(s.official_record_page), ''), '0') AS page
                FROM sales s
                JOIN properties p ON p.id = s.property_id
                LEFT JOIN counties c ON c.id = p.county_id
                LEFT JOIN addresses a ON a.property_id = s.property_id
                WHERE s.sale_date BETWEEN ? AND ?%s
            )
            SELECT property_id, sale_date, sale_price, code, description, county_id, fips_code, dor_code,
                   building_heated_area, zip,
                   (instrument IS NOT NULL AND MIN(property_id) OVER by_instrument <> MAX(property_id) OVER by_instrument)
                   OR (book IS NOT NULL AND page IS NOT NULL
                       AND MIN(property_id) OVER by_book_page <> MAX(property_id) OVER by_book_page) AS multi_parcel_deed,
                   ROW_NUMBER() OVER by_parcel > 1 AS duplicate
            FROM raw
            WINDOW by_instrument AS (PARTITION BY county_id, sale_date, sale_price, instrument),
                   by_book_page AS (PARTITION BY county_id, sale_date, sale_price, book, page),
                   by_parcel AS (PARTITION BY property_id, sale_date, sale_price ORDER BY id)
            """;
    private static final String INVALID_DATES = " OR s.sale_date < ? OR s.sale_date > ?";

    private static final String DELETE = """
            DELETE FROM market_evidence_observations
            WHERE source = '%s' AND evidence_type = 'SALE' AND period_start BETWEEN ? AND ?
            """.formatted(SOURCE);

    /** 3-month rows are replaced by the month they end in. */
    private static final String DELETE_WINDOWS = """
            DELETE FROM market_evidence_observations
            WHERE source = '%s' AND evidence_type = 'SALE' AND period_end BETWEEN ? AND ?
            """.formatted(WINDOW_SOURCE);

    /** County rows are named after the county; the state is the county's. {@code %s} is the source. */
    private static final String INSERT_ROW = """
            INSERT INTO market_evidence_observations (evidence_type, source, source_dataset, source_release_date,
                geography_level, geography_code, geography_name, state_id, county_id, period_start, period_end,
                observation_kind, currency, sale_count, median_sale_price, average_sale_price,
                median_sale_price_per_sqft, imported_at, import_job_id, created_at, updated_at)
            SELECT 'SALE', '%s', ?, ?, ?, ?, CASE WHEN ? = 'COUNTY' THEN c.name END, c.state_id, c.id, ?, ?,
                'ACTUAL', 'USD', ?, ?, ?, ?, ?, ?, now(), now()
            FROM counties c WHERE c.id = ?
            """;
    private static final String INSERT = INSERT_ROW.formatted(SOURCE);
    private static final String INSERT_WINDOW = INSERT_ROW.formatted(WINDOW_SOURCE);

    private final JdbcTemplate jdbc;
    private final JdbcTemplate streaming;

    public JdbcRecordedSaleRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        DataSource dataSource = jdbc.getDataSource();
        this.streaming = new JdbcTemplate(dataSource);
        this.streaming.setFetchSize(FETCH_SIZE);
    }

    /**
     * Streams the sales dated {@code from} to {@code to} (inclusive) to the consumer; with {@code invalidDatesAfter}
     * also every sale dated before {@code earliest} or after that date. Must run inside a transaction, for the
     * cursor.
     *
     * @param qualifiedCodes codes whose description is read (the only ones a description rule can change)
     */
    public void streamSales(LocalDate from, LocalDate to, LocalDate earliest, LocalDate invalidDatesAfter,
            Collection<String> qualifiedCodes, Consumer<RecordedSale> consumer) {
        String sql = SALES.formatted(invalidDatesAfter == null ? "" : INVALID_DATES);
        streaming.query(sql, statement -> {
            statement.setArray(1, statement.getConnection().createArrayOf("text", qualifiedCodes.toArray()));
            statement.setDate(2, Date.valueOf(from));
            statement.setDate(3, Date.valueOf(to));
            if (invalidDatesAfter != null) {
                statement.setDate(4, Date.valueOf(earliest));
                statement.setDate(5, Date.valueOf(invalidDatesAfter));
            }
        }, (RowCallbackHandler) (ResultSet rs) -> {
            Date date = rs.getDate("sale_date");
            Long countyId = rs.getObject("county_id", Long.class);
            consumer.accept(new RecordedSale(rs.getLong("property_id"), date == null ? null : date.toLocalDate(),
                    rs.getBigDecimal("sale_price"), rs.getString("code"), rs.getString("description"),
                    countyId, rs.getString("fips_code"), rs.getString("dor_code"),
                    rs.getBigDecimal("building_heated_area"), rs.getString("zip"), rs.getBoolean("multi_parcel_deed"),
                    rs.getBoolean("duplicate")));
        });
    }

    /**
     * Deletes the rows of this source whose month starts {@code firstMonth} to {@code lastMonth} and inserts the
     * given ones; call it in one transaction so readers see either the old months or the new ones.
     *
     * @return rows deleted
     */
    public int replaceMonths(LocalDate firstMonth, LocalDate lastMonth, List<RecordedSaleMonth> rows,
                             String sourceDataset, LocalDate releaseDate, String jobId, Instant importedAt) {
        int deleted = jdbc.update(DELETE, Date.valueOf(firstMonth), Date.valueOf(lastMonth));
        insert(INSERT, rows, 1, sourceDataset, releaseDate, jobId, importedAt);
        return deleted;
    }

    /**
     * SCRUM-221: deletes the {@value #WINDOW_SOURCE} rows ending in the months {@code firstMonth} to
     * {@code lastMonth} and inserts the given ones, each covering its month and the 2 before. Call it in the same
     * transaction as {@link #replaceMonths}.
     *
     * @param rows one per ZIP or county and window, {@code month} being the window's last month
     * @return rows deleted
     */
    public int replaceWindows(LocalDate firstMonth, LocalDate lastMonth, List<RecordedSaleMonth> rows,
                              String sourceDataset, LocalDate releaseDate, String jobId, Instant importedAt) {
        int deleted = jdbc.update(DELETE_WINDOWS, Date.valueOf(firstMonth),
                Date.valueOf(lastMonth.plusMonths(1).minusDays(1)));
        insert(INSERT_WINDOW, rows, WINDOW_MONTHS, sourceDataset, releaseDate, jobId, importedAt);
        return deleted;
    }

    /** Inserts rows covering {@code months} calendar months that end with each row's month. */
    private void insert(String sql, List<RecordedSaleMonth> rows, int months, String sourceDataset,
                        LocalDate releaseDate, String jobId, Instant importedAt) {
        Timestamp imported = Timestamp.from(importedAt);
        jdbc.batchUpdate(sql, rows, BATCH_SIZE, (statement, row) -> {
            String level = row.level().name();
            statement.setString(1, sourceDataset);
            statement.setDate(2, releaseDate == null ? null : Date.valueOf(releaseDate));
            statement.setString(3, level);
            statement.setString(4, row.code());
            statement.setString(5, level);
            statement.setDate(6, Date.valueOf(row.month().minusMonths(months - 1L)));
            statement.setDate(7, Date.valueOf(row.month().plusMonths(1).minusDays(1)));
            statement.setInt(8, row.saleCount());
            statement.setBigDecimal(9, row.medianPrice());
            statement.setBigDecimal(10, row.averagePrice());
            setAmount(statement, 11, row.medianPricePerSqft());
            statement.setTimestamp(12, imported);
            statement.setString(13, jobId);
            statement.setLong(14, row.countyId());
        });
    }

    private static void setAmount(java.sql.PreparedStatement statement, int index, BigDecimal value)
            throws java.sql.SQLException {
        if (value == null) statement.setNull(index, Types.NUMERIC);
        else statement.setBigDecimal(index, value);
    }
}
