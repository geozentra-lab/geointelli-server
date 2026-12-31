package com.geointelli.ai.property.service.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.geointelli.ai.property.service.enums.Amenity;
import com.geointelli.ai.property.service.repository.AmenityIndexReader.CountyCoverage;

/**
 * The SQL of {@link JdbcAmenityIndexReader} on an in-memory H2 database with the tables of migration V78: the rules
 * of {@link Amenity}, the latest roll year, and the county counts.
 */
class JdbcAmenityIndexReaderTest {

    private JdbcTemplate jdbc;
    private JdbcAmenityIndexReader reader;

    @BeforeEach
    void setup() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
            "jdbc:h2:mem:amenity-index-reader-" + System.nanoTime() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE counties(id BIGINT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE properties(id BIGINT PRIMARY KEY, county_id BIGINT)");
        jdbc.execute("CREATE TABLE extra_features(id BIGINT PRIMARY KEY, property_id BIGINT, description VARCHAR, "
            + "roll_year INTEGER)");
        reader = new JdbcAmenityIndexReader(dataSource);
    }

    private void county(long id) {
        jdbc.update("INSERT INTO counties VALUES(?)", id);
    }

    private void property(long id, Long county) {
        jdbc.update("INSERT INTO properties VALUES(?, ?)", id, county);
    }

    private void feature(long property, Integer year, String description) {
        Long next = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) + 1 FROM extra_features", Long.class);
        jdbc.update("INSERT INTO extra_features VALUES(?, ?, ?, ?)", next, property, description, year);
    }

    private List<String> amenitiesOf(long property) {
        return jdbc.queryForList("SELECT amenity FROM property_amenities WHERE property_id = ? ORDER BY amenity",
            String.class, property);
    }

    @Test
    @DisplayName("Without the tables of V78, tablesExist is false")
    void tablesMissing() {
        assertThat(reader.tablesExist()).isFalse();
        AmenityIndexTables.create(jdbc);
        assertThat(reader.tablesExist()).isTrue();
    }

    @Test
    @DisplayName("A property gets one row per amenity it shows, by the rules of Amenity, in any case")
    void rowsFollowTheRules() {
        AmenityIndexTables.create(jdbc);
        county(31);
        property(1, 31L);
        feature(1, 2026, "POOL - RESIDENTIAL");
        feature(1, 2026, "SWPOOL");                   // a second pool feature: still one row
        feature(1, 2026, "Garage 2 Vehicle");
        property(2, 31L);
        feature(2, 2026, "WHIRLPOOL");                // a spa, not a pool
        feature(2, 2026, "LOADING DOCK");             // no dock
        feature(2, 2026, "FIREPLACE NON-FUNCTIONING");
        property(3, 31L);
        feature(3, 2026, "BOAT LIFT");
        feature(3, 2026, "FIRE PLACE");
        feature(3, 2026, null);                       // no description: ignored

        Map<Amenity, Integer> written = reader.rebuild().orElseThrow();

        assertThat(amenitiesOf(1)).containsExactly("GARAGE", "POOL");
        assertThat(amenitiesOf(2)).containsExactly("SPA");
        assertThat(amenitiesOf(3)).containsExactly("DOCK", "FIREPLACE");
        assertThat(written).containsEntry(Amenity.POOL, 1).containsEntry(Amenity.SPA, 1)
            .containsEntry(Amenity.GARAGE, 1).containsEntry(Amenity.FIREPLACE, 1).containsEntry(Amenity.DOCK, 1);
    }

    @Test
    @DisplayName("Only the latest roll year counts; without any roll year, every feature counts")
    void latestRollYearOnly() {
        AmenityIndexTables.create(jdbc);
        county(31);
        property(1, 31L);
        feature(1, 2024, "POOL");                     // removed since
        feature(1, 2026, "GARAGE");
        feature(1, null, "BOAT DOCK");                // no year while the property has years: left out
        property(2, 31L);
        feature(2, null, "POOL");                     // no year at all: counts
        property(3, 31L);
        feature(3, 2025, "POOL");
        feature(3, 2026, null);                       // the latest year has an empty row only: still the latest

        reader.rebuild();

        assertThat(amenitiesOf(1)).containsExactly("GARAGE");
        assertThat(jdbc.queryForObject("SELECT roll_year FROM property_amenities WHERE property_id = 1",
            Integer.class)).isEqualTo(2026);
        assertThat(amenitiesOf(2)).containsExactly("POOL");
        assertThat(amenitiesOf(3)).isEmpty();
    }

    @Test
    @DisplayName("The coverage counts, per county, the properties showing each amenity and those with features")
    void coverageCountsPerCounty() {
        AmenityIndexTables.create(jdbc);
        county(31);
        county(32);
        property(1, 31L);
        feature(1, 2026, "POOL");
        property(2, 31L);
        feature(2, 2026, "POOL");
        feature(2, 2026, "GARAGE");
        property(3, 31L);
        feature(3, 2026, "COVERED PATIO");            // with features, no amenity
        property(4, 31L);                             // no feature: not counted
        property(5, 32L);
        feature(5, 2026, "DOCK");
        property(6, null);
        feature(6, 2026, "POOL");                     // no county: has its row, counts in no county

        reader.rebuild();

        assertThat(reader.coverage()).containsExactly(
            new CountyCoverage(31, Amenity.GARAGE, 1, 3),
            new CountyCoverage(31, Amenity.POOL, 2, 3),
            new CountyCoverage(32, Amenity.DOCK, 1, 1));
        assertThat(amenitiesOf(6)).containsExactly("POOL");
    }

    @Test
    @DisplayName("A rebuild replaces every row: a feature gone since leaves no row behind")
    void rebuildReplacesEveryRow() {
        AmenityIndexTables.create(jdbc);
        county(31);
        property(1, 31L);
        feature(1, 2026, "POOL");
        reader.rebuild();
        assertThat(amenitiesOf(1)).containsExactly("POOL");

        jdbc.update("DELETE FROM extra_features");
        Map<Amenity, Integer> written = reader.rebuild().orElseThrow();

        assertThat(amenitiesOf(1)).isEmpty();
        assertThat(reader.coverage()).isEmpty();
        assertThat(written.values()).containsOnly(0);
    }
}
