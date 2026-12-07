package com.geointelli.ai.property.service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Opt-in checks of migrations V54 and V55 (SCRUM-207) on a real PostgreSQL, with the same rules as
 * UserSearchDatabaseTest: a schema of its own on a dedicated local test database whose name ends with _test, dropped
 * afterwards; never the application's database.
 */
@EnabledIfEnvironmentVariable(named = "ENVIRONMENTAL_TEST_DB_URL", matches = ".+")
class CountyCrimeScoreDatabaseTest {

    private static final String SCHEMA = "county_crime_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");

    private static JdbcTemplate jdbc;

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
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
        }
        dataSource.setCurrentSchema(SCHEMA);
        jdbc = new JdbcTemplate(dataSource);
        // counties as the migrations need them, with the FIPS codes of V42
        jdbc.execute("CREATE TABLE counties (id BIGSERIAL PRIMARY KEY, name VARCHAR(100), fips_code CHAR(5) UNIQUE)");
        var fips = Pattern.compile("\\('(12\\d{3})', '([^']+)'\\)")
            .matcher(Files.readString(MIGRATIONS.resolve("V42__add_environmental_reference_data.sql")));
        while (fips.find()) {
            jdbc.update("INSERT INTO counties (fips_code, name) VALUES (?, ?)", fips.group(1), fips.group(2));
        }
        jdbc.update("INSERT INTO counties (fips_code, name) VALUES ('13121', 'Fulton')");
        apply();
    }

    @AfterAll
    static void cleanup() {
        // SCHEMA is generated here, never supplied by a caller; the database URL is checked above.
        if (jdbc != null) jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
    }

    private static void apply() throws Exception {
        for (String file : List.of("V54__add_county_crime_scores.sql", "V55__insert_county_crime_scores.sql")) {
            jdbc.execute(Files.readString(MIGRATIONS.resolve(file)));
        }
    }

    private static List<Map<String, Object>> rows() {
        return jdbc.queryForList("SELECT * FROM county_crime_scores ORDER BY id");
    }

    @Test
    @DisplayName("Each of the 67 Florida counties has one row with score, source, URL and date")
    void everyFloridaCounty() {
        assertThat(rows()).hasSize(67).allSatisfy(row -> {
            assertThat(row).containsEntry("method_version", "fdle-rate-percentile-v1").containsEntry("data_year", 2020);
            assertThat(row.get("score")).isNotNull();
            assertThat(row.get("source_value")).isNotNull();
            assertThat(row.get("source_name")).isNotNull();
            assertThat(row.get("source_url")).asString().startsWith("https://www.fdle.state.fl.us/");
            assertThat(row.get("collected_on")).isNotNull();
            assertThat(row.get("rating_label")).isNull();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM county_crime_scores s JOIN counties c ON c.id = s.county_id"
            + " WHERE c.fips_code = '13121'", Long.class)).isZero();
    }

    @Test
    @DisplayName("Applying the migrations again changes nothing")
    void applyTwice() throws Exception {
        List<Map<String, Object>> before = rows();
        apply();
        assertThat(rows()).isEqualTo(before);
    }

    @Test
    @DisplayName("A score above 100, a value without scale and a second row of a county are refused")
    void constraints() {
        assertThatThrownBy(() -> jdbc.update("UPDATE county_crime_scores SET score = 101"))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE county_crime_scores SET source_scale = NULL"))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO county_crime_scores (county_id, method_version, score,"
            + " source_name, source_url, data_year, collected_on) SELECT county_id, method_version, score, source_name,"
            + " source_url, data_year, collected_on FROM county_crime_scores LIMIT 1"))
            .isInstanceOf(DataIntegrityViolationException.class);
    }
}
