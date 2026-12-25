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

/** The address a contact request names, read with the property in one query (H2 in PostgreSQL mode). */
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
        jdbc.execute("CREATE TABLE properties (id BIGINT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE addresses (id BIGINT PRIMARY KEY, property_id BIGINT, address VARCHAR(255),"
            + " city VARCHAR(255))");
        jdbc.update("INSERT INTO properties (id) VALUES (100), (101), (102)");
        jdbc.update("INSERT INTO addresses (id, property_id, address, city) VALUES"
            + " (1, 100, '13111 SW 82nd St', 'Miami'), (2, 102, '400 Ocean Dr', NULL)");
    }

    @Test
    @DisplayName("A property with an address returns its street address and city")
    void addressAndCity() {
        var found = properties.findContactAddress(100L).orElseThrow();

        assertThat(found.getAddress()).isEqualTo("13111 SW 82nd St");
        assertThat(found.getCity()).isEqualTo("Miami");
    }

    @Test
    @DisplayName("A property without an address is found, with both values null")
    void propertyWithoutAddress() {
        var found = properties.findContactAddress(101L);

        assertThat(found).isPresent();
        assertThat(found.get().getAddress()).isNull();
        assertThat(found.get().getCity()).isNull();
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
