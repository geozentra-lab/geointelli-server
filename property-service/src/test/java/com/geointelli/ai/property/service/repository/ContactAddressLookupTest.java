package com.geointelli.ai.property.service.repository;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * The address a contact request names and the property's state, read with the property in one query (H2 in
 * PostgreSQL mode).
 */
@DataJpaTest(showSql = false, properties = {
    "spring.datasource.url=jdbc:h2:mem:contact-address-lookup;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=none",
    "spring.flyway.enabled=false"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class ContactAddressLookupTest {
    @Autowired PropertyRepository properties;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void properties() {
        jdbc.execute("DROP TABLE IF EXISTS addresses");
        jdbc.execute("DROP TABLE IF EXISTS properties");
        jdbc.execute("DROP TABLE IF EXISTS counties");
        jdbc.execute("DROP TABLE IF EXISTS states");
        jdbc.execute("CREATE TABLE states (id BIGINT PRIMARY KEY, code VARCHAR(2) NOT NULL)");
        jdbc.execute("CREATE TABLE counties (id BIGINT PRIMARY KEY, state_id BIGINT NOT NULL)");
        jdbc.execute("CREATE TABLE properties (id BIGINT PRIMARY KEY, county_id BIGINT)");
        jdbc.execute("CREATE TABLE addresses (id BIGINT PRIMARY KEY, property_id BIGINT, address VARCHAR(255),"
            + " city VARCHAR(255))");
        jdbc.update("INSERT INTO states (id, code) VALUES (1, 'FL'), (2, 'AZ')");
        jdbc.update("INSERT INTO counties (id, state_id) VALUES (10, 1), (20, 2)");
        // 103 lies in Arizona; 101 has neither an address nor a county
        jdbc.update("INSERT INTO properties (id, county_id) VALUES (100, 10), (101, NULL), (102, 10), (103, 20)");
        jdbc.update("INSERT INTO addresses (id, property_id, address, city) VALUES"
            + " (1, 100, '13111 SW 82nd St', 'Miami'), (2, 102, '400 Ocean Dr', NULL)");
    }

    @Test
    @DisplayName("A property with an address returns its street address and city")
    void addressAndCity() {
        var found = properties.findContactAddress(100L).orElseThrow();

        assertThat(found.getAddress()).isEqualTo("13111 SW 82nd St");
        assertThat(found.getCity()).isEqualTo("Miami");
        assertThat(found.getStateCode()).isEqualTo("FL");
    }

    @Test
    @DisplayName("The state comes from the property's county, also without an address")
    void stateFromTheCounty() {
        var found = properties.findContactAddress(103L).orElseThrow();

        assertThat(found.getStateCode()).isEqualTo("AZ");
        assertThat(found.getAddress()).isNull();
        assertThat(found.getCity()).isNull();
    }

    @Test
    @DisplayName("A property without an address or a county is found, with every value null")
    void propertyWithoutAddress() {
        var found = properties.findContactAddress(101L);

        assertThat(found).isPresent();
        assertThat(found.get().getAddress()).isNull();
        assertThat(found.get().getCity()).isNull();
        assertThat(found.get().getStateCode()).isNull();
    }

    @Test
    @DisplayName("An address without a city returns the street address only")
    void addressWithoutCity() {
        var found = properties.findContactAddress(102L).orElseThrow();

        assertThat(found.getAddress()).isEqualTo("400 Ocean Dr");
        assertThat(found.getCity()).isNull();
    }

    @Test
    @DisplayName("A missing property is not found")
    void missingProperty() {
        assertThat(properties.findContactAddress(999L)).isEmpty();
    }
}
