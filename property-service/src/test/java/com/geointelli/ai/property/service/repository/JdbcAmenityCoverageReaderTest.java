package com.geointelli.ai.property.service.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.geointelli.ai.property.service.enums.Amenity;

/**
 * The SQL pass of {@link JdbcAmenityCoverageReader} (SCRUM-124) on an in-memory H2 database: a county publishes an
 * amenity when one of its properties has a feature showing it, by the rules of {@link Amenity}.
 */
class JdbcAmenityCoverageReaderTest {

    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setup() {
        dataSource = new DriverManagerDataSource(
            "jdbc:h2:mem:amenity-coverage-reader-" + System.nanoTime() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE properties(id BIGINT PRIMARY KEY, county_id BIGINT)");
        jdbc.execute("CREATE TABLE extra_features(id BIGINT PRIMARY KEY, property_id BIGINT, description VARCHAR)");
    }

    private void feature(long id, long property, Long county, String description) {
        if (jdbc.queryForObject("SELECT count(*) FROM properties WHERE id = ?", Long.class, property) == 0) {
            jdbc.update("INSERT INTO properties VALUES(?, ?)", property, county);
        }
        jdbc.update("INSERT INTO extra_features VALUES(?, ?, ?)", id, property, description);
    }

    @Test
    @DisplayName("Each amenity lists the counties where one property shows it; look-alikes and gaps are ignored")
    void countiesPublishingEachAmenity() {
        feature(1, 1, 31L, "POOL - RESIDENTIAL");
        feature(2, 1, 31L, "FIREPLACE NON-FUNCTIONING"); // shows no fireplace
        feature(3, 2, 31L, "Garage 2 Vehicle");          // any case
        feature(4, 3, 32L, "SWPOOL");
        feature(5, 3, 32L, "LOADING DOCK");              // shows no dock
        feature(6, 4, 33L, "COVERED PATIO");             // a county with features, none of these amenities
        feature(7, 5, 34L, "WHIRLPOOL");                 // a spa, not a pool
        feature(8, 6, 35L, "BOAT LIFT");
        feature(9, 6, 35L, "FIREPLACE");
        feature(10, 7, null, "POOL");                    // a property without a county: ignored
        feature(11, 8, 36L, null);                       // a feature without a description: ignored

        Map<Amenity, Set<Long>> counties = new JdbcAmenityCoverageReader(dataSource).countiesPublishingEachAmenity();

        assertThat(counties).containsOnlyKeys(Amenity.values());
        assertThat(counties.get(Amenity.POOL)).containsExactlyInAnyOrder(31L, 32L);
        assertThat(counties.get(Amenity.SPA)).containsExactly(34L);
        assertThat(counties.get(Amenity.GARAGE)).containsExactly(31L);
        assertThat(counties.get(Amenity.FIREPLACE)).containsExactly(35L);
        assertThat(counties.get(Amenity.DOCK)).containsExactly(35L);
    }

    @Test
    @DisplayName("Without any extra feature, every amenity has no publishing county")
    void noFeatureNoCounty() {
        Map<Amenity, Set<Long>> counties = new JdbcAmenityCoverageReader(dataSource).countiesPublishingEachAmenity();

        assertThat(counties).containsOnlyKeys(Amenity.values());
        assertThat(counties.values()).allSatisfy(ids -> assertThat(ids).isEmpty());
    }
}
