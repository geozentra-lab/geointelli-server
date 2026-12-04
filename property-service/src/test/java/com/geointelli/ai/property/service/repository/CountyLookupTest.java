package com.geointelli.ai.property.service.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.hibernate.Hibernate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.geointelli.ai.property.service.entity.County;

/**
 * Runs the county lookup of the imports (SCRUM-208) on its real queries: the exact name first, then the name compared
 * as migration V59 compares it, so an import spelling finds the Census county instead of creating a second one.
 */
@DataJpaTest(showSql = false, properties = {
        "spring.datasource.url=jdbc:h2:mem:county-lookup;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class CountyLookupTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    CountyRepository counties;

    @BeforeEach
    void setup() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS states(id BIGINT PRIMARY KEY, code VARCHAR(2), name VARCHAR(100), "
                + "created_at TIMESTAMP, updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS counties(id BIGINT PRIMARY KEY, name VARCHAR(100), state_id BIGINT, "
                + "fips_code CHAR(5), created_at TIMESTAMP, updated_at TIMESTAMP)");
        jdbc.update("INSERT INTO states VALUES (1, 'FL', 'Florida', NOW(), NOW()), (2, 'GA', 'Georgia', NOW(), NOW())");
        jdbc.update("""
                INSERT INTO counties VALUES
                    (10, 'Palm Beach', 1, '12099', NOW(), NOW()),
                    (11, 'St. Lucie', 1, '12111', NOW(), NOW()),
                    (12, 'DeSoto', 1, '12027', NOW(), NOW()),
                    (13, 'Orange', 1, '12095', NOW(), NOW()),
                    (14, 'Orange', 2, '13195', NOW(), NOW()),
                    (15, 'SantaRosa', 1, NULL, NOW(), NOW()),
                    (16, 'Santa Rosa', 1, '12113', NOW(), NOW())
                """);
    }

    private long id(String county, String state) {
        Optional<County> found = counties.findByCountyAndState(county, state);
        assertTrue(found.isPresent(), county + ", " + state + " not found");
        assertTrue(Hibernate.isInitialized(found.get().getState()), "the state is fetched with the county");
        return found.get().getId();
    }

    @Test
    @DisplayName("The exact name, without case, in a state given by code or name")
    void exactName() {
        assertEquals(10L, id("palm beach", "fl"));
        assertEquals(13L, id("Orange", "Florida"));
        assertEquals(14L, id("ORANGE", "ga"));
    }

    @Test
    @DisplayName("An import spelling finds the Census county instead of missing it")
    void importSpellingFindsCensusCounty() {
        assertEquals(10L, id("PalmBeach", "FL"));
        assertEquals(10L, id("palm-beach", "florida"));
        assertEquals(11L, id("Saint Lucie", "FL"));
        assertEquals(11L, id("St Lucie", "FL"));
        assertEquals(12L, id("De Soto", "FL"));
    }

    @Test
    @DisplayName("An exact name still wins; among other matches the county with a FIPS code wins")
    void exactNameThenFipsCode() {
        assertEquals(15L, id("SantaRosa", "FL"));
        assertEquals(16L, id("Santa Rosa", "FL"));
        assertEquals(16L, id("santa-rosa", "FL"));
    }

    @Test
    @DisplayName("Nothing for another county, another state or an unknown state")
    void noMatch() {
        assertEquals(Optional.empty(), counties.findByCountyAndState("Broward", "FL"));
        assertEquals(Optional.empty(), counties.findByCountyAndState("PalmBeach", "GA"));
        assertEquals(Optional.empty(), counties.findByCountyAndState("Palm Beach", "XX"));
    }
}
