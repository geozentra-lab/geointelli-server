package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.dto.PropertySearchResponse;
import com.geointelli.ai.property.service.dto.StateDTO;
import com.geointelli.ai.property.service.repository.JdbcAmenityCoverageReader;
import com.geointelli.ai.property.service.repository.PlaceSearchReader;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.PropertySearchValidationService;

/**
 * The price filter of the property search, run by the real Criteria queries on an in-memory H2 database: only the
 * shown ZentraValue (a stored estimate with status supported or limited and a price) matches, both bounds are
 * inclusive, and a whole state filtered by price is searched with one query instead of county by county.
 */
@DataJpaTest(showSql = false, properties = {
    "spring.datasource.url=jdbc:h2:mem:property-search-price;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false",
    "spring.jpa.properties.hibernate.session_factory.statement_inspector="
        + "com.geointelli.ai.property.service.service.impl.RecordedStatements"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({PropertySearchServiceImpl.class, AmenityCoverageServiceImpl.class, JdbcAmenityCoverageReader.class})
class PropertySearchPriceFilterTest {

    /** A query over the state's county list: the single query. */
    private static final String IN_COUNTIES = "\\w+\\.county_id in ?\\(";
    /** A query over one county: the search county by county. */
    private static final String ONE_COUNTY = "\\w+\\.county_id ?= ?\\?";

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
        jdbc.execute("CREATE TABLE IF NOT EXISTS property_value_predictions(id BIGINT PRIMARY KEY, "
            + "property_id BIGINT NOT NULL, predicted_price NUMERIC(38, 2), valuation_status VARCHAR(12))");
        jdbc.update("INSERT INTO states VALUES(1, 'FL', 'Florida')");
        jdbc.update("INSERT INTO counties VALUES(31, 'Miami-Dade', 1)");
        jdbc.update("INSERT INTO counties VALUES(32, 'Broward', 1)");
        StateDTO florida = new StateDTO();
        florida.setId(1L);
        florida.setCode("FL");
        florida.setName("Florida");
        when(locationService.requireState("fl")).thenReturn(florida);
        when(places.countyIdsOfState(1L)).thenReturn(List.of(31L, 32L));

        property(1, 31, "supported", "350000");
        property(2, 31, "limited", "450000");
        property(3, 31, "unsupported", "400000");
        property(4, 31, null, "400000");          // estimate published without a status
        property(5, 31, null, null);              // no estimate at all (no row below)
        property(6, 31, "supported", null);      // supported, but without a price
        property(7, 31, "supported", "900000");
        property(8, 31, "supported", "300000.00");  // exactly the lower bound
        property(9, 32, "limited", "500000.00");    // exactly the upper bound, in the other county
        property(10, 32, "supported", "299999.99");
        property(11, 32, "limited", "500000.01");
    }

    /** A property of the county; with an estimate row unless both status and price are null. */
    private void property(long id, long county, String status, String price) {
        jdbc.update("INSERT INTO properties VALUES(?, ?)", id, county);
        jdbc.update("INSERT INTO addresses VALUES(?, ?)", id, id);
        if (status != null || price != null) {
            jdbc.update("INSERT INTO property_value_predictions VALUES(?, ?, ?, ?)", 100 + id, id,
                price == null ? null : new BigDecimal(price), status);
        }
    }

    private static PropertySearchRequest florida(String minPrice, String maxPrice) {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setState("fl");
        request.setMinPrice(minPrice == null ? null : new BigDecimal(minPrice));
        request.setMaxPrice(maxPrice == null ? null : new BigDecimal(maxPrice));
        return request;
    }

    @Test
    @DisplayName("Only a supported or limited estimate with a price in the range matches; both bounds are inclusive")
    void onlyTheShownValueMatches() {
        assertThat(search.findMatchingIds(florida("300000", "500000"), 0, 100)).containsExactly(1L, 2L, 8L, 9L);
        assertThat(search.findMatchingIds(florida("450000", null), 0, 100)).containsExactly(2L, 7L, 9L, 11L);
        assertThat(search.findMatchingIds(florida(null, "300000"), 0, 100)).containsExactly(8L, 10L);
        assertThat(search.findMatchingIds(florida("350000", "350000"), 0, 100)).containsExactly(1L);
        assertThat(search.findMatchingIds(florida("0", "0"), 0, 100)).isEmpty();
        // without a price filter, properties without a shown value are still found
        assertThat(search.findMatchingIds(florida(null, null), 0, 100)).hasSize(11);
    }

    @Test
    @DisplayName("A whole state filtered by price is counted with one query, with the same rule as the page")
    void wholeStateByPriceRunsAsOneQuery() {
        PropertySearchRequest byPrice = florida("300000", "500000");
        byPrice.setPage(1);
        byPrice.setSize(100); // past the matches: only the count runs

        RecordedStatements.SQL.clear();
        PropertySearchResponse response = search.search(byPrice);

        assertThat(response.totalElements()).isEqualTo(4);
        assertThat(response.totalElementsExact()).isTrue();
        assertThat(response.content()).isEmpty();
        assertThat(RecordedStatements.SQL).hasSize(1)
            .allSatisfy(sql -> assertThat(sql).containsPattern(IN_COUNTIES).doesNotContainPattern(ONE_COUNTY));
    }

    @Test
    @DisplayName("The same state without a price filter is still counted county by county")
    void wholeStateWithoutPriceRunsCountyByCounty() {
        PropertySearchRequest all = florida(null, null);
        all.setPage(1);
        all.setSize(100);

        RecordedStatements.SQL.clear();
        PropertySearchResponse response = search.search(all);

        assertThat(response.totalElements()).isEqualTo(11);
        assertThat(RecordedStatements.SQL).hasSize(2)
            .allSatisfy(sql -> assertThat(sql).containsPattern(ONE_COUNTY).doesNotContainPattern(IN_COUNTIES));
    }
}
