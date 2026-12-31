package com.geointelli.ai.property.service.repository;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/**
 * Editing a saved search stops the running checks of its alerts and clears their match totals, so the monitoring
 * response never shows the total of the old filters. Runs on H2 in PostgreSQL mode with the alert state table of
 * V20 and the total column of V75.
 */
class AlertRescheduleTotalMatchesTest {
    private final Instant now = Instant.parse("2026-12-22T10:00:00Z");
    private final Instant earlier = Instant.parse("2026-12-22T09:00:00Z");
    private JdbcTemplate jdbc;
    private AlertMonitoringRepository repository;

    @BeforeEach
    void setup() throws Exception {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:alert-reschedule-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE saved_searches(id BIGINT PRIMARY KEY, paused BOOLEAN DEFAULT FALSE)");
        jdbc.execute("CREATE TABLE alert_rules(id BIGINT PRIMARY KEY, saved_search_id BIGINT REFERENCES saved_searches(id), "
                + "paused BOOLEAN DEFAULT FALSE)");
        // only the alert state table of V20 (its outbox uses JSONB, which H2 does not read), with the PostgreSQL
        // TIMESTAMPTZ spelled the standard way H2 knows
        String v20 = new String(new ClassPathResource("db/migration/V20__add_alert_monitoring_and_outbox.sql")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        Arrays.stream(v20.split(";")).map(String::trim)
                .filter(statement -> statement.contains("alert_evaluation_states"))
                .map(statement -> statement.replace("TIMESTAMPTZ", "TIMESTAMP WITH TIME ZONE"))
                .forEach(jdbc::execute);
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V75__add_alert_scan_total_matches.sql"))
                .execute(source);
        jdbc.update("INSERT INTO saved_searches(id) VALUES (1),(2)");
        jdbc.update("INSERT INTO alert_rules(id,saved_search_id) VALUES (1,1),(2,1),(3,2)");
        for (long rule = 1; rule <= 3; rule++)
            jdbc.update("INSERT INTO alert_evaluation_states(rule_id,running,status,matched_count,total_matches,"
                    + "next_evaluation_at) VALUES (?,TRUE,'SCANNING',41500,80000,?)", rule, Timestamp.from(earlier));
        repository = new AlertMonitoringRepository(jdbc);
    }

    private Map<String, Object> state(long rule) {
        return jdbc.queryForMap("SELECT running,status,total_matches FROM alert_evaluation_states WHERE rule_id=?", rule);
    }

    private Instant nextEvaluation(long rule) {
        return jdbc.queryForObject("SELECT next_evaluation_at FROM alert_evaluation_states WHERE rule_id=?",
                Timestamp.class, rule).toInstant();
    }

    @Test
    void editingASearchClearsTheTotalOfEveryAlertOnIt() {
        repository.rescheduleSearch(1, now);

        for (long rule : new long[] { 1, 2 }) {
            Map<String, Object> state = state(rule);
            assertNull(state.get("total_matches"), "rule " + rule);
            assertEquals(false, state.get("running"));
            assertEquals("READY", state.get("status"));
            assertEquals(now, nextEvaluation(rule));
        }
        // an alert on another search keeps its running check and its total
        Map<String, Object> other = state(3);
        assertEquals(80000L, ((Number) other.get("total_matches")).longValue());
        assertEquals(true, other.get("running"));
        assertEquals("SCANNING", other.get("status"));
        assertEquals(earlier, nextEvaluation(3));
    }
}
