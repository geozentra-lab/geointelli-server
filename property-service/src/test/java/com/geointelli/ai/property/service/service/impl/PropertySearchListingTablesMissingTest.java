package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.dto.StateDTO;
import com.geointelli.ai.property.service.repository.JdbcAmenityCoverageReader;
import com.geointelli.ai.property.service.repository.PlaceSearchReader;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.PropertySearchValidationService;

/**
 * The property search on a database where the listing migrations are not applied (V66 listings, V70 links, V72
 * observations): a search without a listing filter is unchanged, and a listing filter answers 503 instead of finding
 * nothing, which would claim that no property has a listing.
 */
@DataJpaTest(showSql = false, properties = {
    "spring.datasource.url=jdbc:h2:mem:property-search-no-listing-tables;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({PropertySearchServiceImpl.class, AmenityCoverageServiceImpl.class, JdbcAmenityCoverageReader.class})
class PropertySearchListingTablesMissingTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired PropertySearchServiceImpl search;
    @MockBean PropertySearchValidationService validation;
    @MockBean LocationService locationService;
    @MockBean PlaceSearchReader places;

    @BeforeEach
    void setup() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS states(id BIGINT PRIMARY KEY, code VARCHAR, name VARCHAR)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS counties(id BIGINT PRIMARY KEY, name VARCHAR, state_id BIGINT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS properties(id BIGINT PRIMARY KEY, county_id BIGINT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS addresses(id BIGINT PRIMARY KEY, property_id BIGINT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS listing_sources(id BIGINT PRIMARY KEY, code VARCHAR(64), "
            + "authorization_status VARCHAR(16))");
        for (String table : List.of("addresses", "properties", "counties", "states")) {
            jdbc.execute("DELETE FROM " + table);
        }
        jdbc.update("INSERT INTO states VALUES(1, 'FL', 'Florida')");
        jdbc.update("INSERT INTO counties VALUES(31, 'Miami-Dade', 1)");
        for (long id = 1; id <= 3; id++) {
            jdbc.update("INSERT INTO properties VALUES(?, 31)", id);
            jdbc.update("INSERT INTO addresses VALUES(?, ?)", id, id);
        }
        StateDTO florida = new StateDTO();
        florida.setId(1L);
        florida.setCode("FL");
        florida.setName("Florida");
        when(locationService.requireState("fl")).thenReturn(florida);
        when(places.countyIdsOfState(1L)).thenReturn(List.of(31L));
    }

    @AfterEach
    void dropListingTables() {
        jdbc.execute("DROP TABLE IF EXISTS listing_property_matches");
        jdbc.execute("DROP TABLE IF EXISTS listings");
    }

    @Test
    @DisplayName("Without a listing filter the search never reads the listing tables")
    void searchWithoutAListingFilterIsUnchanged() {
        assertThat(search.findMatchingIds(florida(), 0, 100)).containsExactly(1L, 2L, 3L);

        PropertySearchRequest notReduced = florida();
        notReduced.setPriceReduced(false);
        notReduced.setPage(1);
        notReduced.setSize(100); // past the matches: only the count runs
        assertThat(search.search(notReduced).totalElements()).isEqualTo(3);
    }

    @Test
    @DisplayName("Every listing filter answers 503 while the listings table (V66) is missing")
    void listingFiltersAnswer503WithoutTheListingTables() {
        PropertySearchRequest status = florida();
        status.setListingStatus(List.of("FOR_SALE"));
        PropertySearchRequest price = florida();
        price.setMinListPrice(new BigDecimal("300000"));
        PropertySearchRequest reduced = florida();
        reduced.setPriceReduced(true);

        for (PropertySearchRequest request : List.of(status, price, reduced)) {
            assertUnavailable(() -> search.search(request));
            assertUnavailable(() -> search.findMatchingIds(request, 0, 100));
        }
    }

    @Test
    @DisplayName("Price reduced also needs the observations (V72); the other listing filters do not")
    void priceReducedAnswers503WithoutTheObservations() {
        jdbc.execute("CREATE TABLE listings(id BIGINT PRIMARY KEY, source_code VARCHAR(64), "
            + "source_listing_id VARCHAR(40), listing_status VARCHAR(16), asking_price NUMERIC(14, 2), "
            + "listed_at TIMESTAMP WITH TIME ZONE, source_updated_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE listing_property_matches(listing_id BIGINT PRIMARY KEY, status VARCHAR(16), "
            + "property_id BIGINT)");
        PropertySearchRequest status = florida();
        status.setListingStatus(List.of("FOR_SALE"));
        assertThat(search.findMatchingIds(status, 0, 100)).isEmpty();

        PropertySearchRequest reduced = florida();
        reduced.setPriceReduced(true);
        assertUnavailable(() -> search.findMatchingIds(reduced, 0, 100));
    }

    private static void assertUnavailable(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class, e -> {
            assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(e.getReason()).isEqualTo(PropertySearchServiceImpl.LISTING_FILTERS_UNAVAILABLE);
        });
    }

    private static PropertySearchRequest florida() {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setState("fl");
        return request;
    }
}
