package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.List;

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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.dto.PropertySearchResponse;
import com.geointelli.ai.property.service.dto.StateDTO;
import com.geointelli.ai.property.service.repository.AmenityIndexTables;
import com.geointelli.ai.property.service.repository.JdbcAmenityIndexReader;
import com.geointelli.ai.property.service.repository.PlaceSearchReader;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.PropertySearchValidationService;

/**
 * The amenity filters of the property search, from the extra features to the result: the amenity index is filled by
 * the real rebuild, then read by the real Criteria queries, on an in-memory H2 database. true keeps the properties
 * whose extra features show the amenity, false those of a county that publishes it without it, and a property of a
 * county that does not publish it matches neither. The rebuild commits in its own transaction, so this test runs
 * outside one and removes its rows itself.
 */
@DataJpaTest(showSql = false, properties = {
    "spring.datasource.url=jdbc:h2:mem:property-search-amenity;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false",
    "spring.jpa.properties.hibernate.session_factory.statement_inspector="
        + "com.geointelli.ai.property.service.service.impl.RecordedStatements"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({PropertySearchServiceImpl.class, AmenityIndexServiceImpl.class, JdbcAmenityIndexReader.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PropertySearchAmenityFilterTest {

    /** A query over one county: the search county by county. */
    private static final String ONE_COUNTY = "\\w+\\.county_id ?= ?\\?";

    @Autowired JdbcTemplate jdbc;
    @Autowired PropertySearchServiceImpl search;
    @MockBean PropertySearchValidationService validation;
    @MockBean LocationService locationService;
    @MockBean PlaceSearchReader places;
    @Autowired AmenityIndexServiceImpl amenityIndex;

    @BeforeEach
    void setup() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS states(id BIGINT PRIMARY KEY, code VARCHAR, name VARCHAR)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS counties(id BIGINT PRIMARY KEY, name VARCHAR, state_id BIGINT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS properties(id BIGINT PRIMARY KEY, county_id BIGINT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS addresses(id BIGINT PRIMARY KEY, property_id BIGINT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS extra_features(id BIGINT PRIMARY KEY, property_id BIGINT, "
            + "description VARCHAR(255), roll_year INTEGER)");
        AmenityIndexTables.create(jdbc);
        jdbc.update("INSERT INTO states VALUES(1, 'FL', 'Florida')");
        jdbc.update("INSERT INTO counties VALUES(31, 'Lake', 1)");
        jdbc.update("INSERT INTO counties VALUES(32, 'Holmes', 1)");
        StateDTO florida = new StateDTO();
        florida.setId(1L);
        florida.setCode("FL");
        florida.setName("Florida");
        when(locationService.requireState("fl")).thenReturn(florida);
        when(places.countyIdsOfState(1L)).thenReturn(List.of(31L, 32L));

        property(1, 31, "POOL - RESIDENTIAL", "GARAGE 2 VEHICLE", "COVERED PATIO");
        property(2, 31, "WHIRLPOOL");                                  // a spa, not a pool
        property(3, 31, "SWPOOL", "SWIMMING POOL", "POOL DECK");       // three pool features, one property
        property(4, 31);                                               // no extra feature at all
        property(5, 31, "PARKING GARAGE", "LOADING DOCK", "PARKING SPACE");
        property(6, 31, "Fireplace Prefab", "BOAT LIFT");              // any case
        property(7, 31, "FIREPLACE NON-FUNCTIONING", "WHIRLPOOL BATH TUB");
        property(8, 32, "POOL", "DET GARAGE");
        property(9, 32, "COVERED PATIO");
        property(10, 32);
        // county 32 publishes pools and garages, never spas, fireplaces or docks
        amenityIndex.refresh();
    }

    @AfterEach
    void cleanup() {
        for (String table : List.of("county_amenity_coverage", "property_amenities", "extra_features", "addresses",
                "properties", "counties", "states")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    private void property(long id, long county, String... features) {
        jdbc.update("INSERT INTO properties VALUES(?, ?)", id, county);
        jdbc.update("INSERT INTO addresses VALUES(?, ?)", id, id);
        for (int i = 0; i < features.length; i++) {
            jdbc.update("INSERT INTO extra_features VALUES(?, ?, ?, ?)", id * 10 + i, id, features[i], 2026);
        }
    }

    private static PropertySearchRequest florida() {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setState("fl");
        return request;
    }

    /** Asks for a page past the matches: only the count runs, so the property cards need no columns here. */
    private static PropertySearchRequest countOnly(PropertySearchRequest request) {
        request.setPage(1);
        request.setSize(100);
        return request;
    }

    private List<Long> ids(PropertySearchRequest request) {
        return search.findMatchingIds(request, 0, 100);
    }

    @Test
    @DisplayName("true keeps the properties whose extra features show the amenity, each once")
    void trueKeepsThePropertiesShowingTheAmenity() {
        PropertySearchRequest pool = florida();
        pool.setHasPool(true);
        assertThat(ids(pool)).as("WHIRLPOOL alone is no pool").containsExactly(1L, 3L, 8L);

        PropertySearchRequest spa = florida();
        spa.setHasSpa(true);
        assertThat(ids(spa)).as("PARKING SPACE and a bath tub are no spa").containsExactly(2L);

        PropertySearchRequest garage = florida();
        garage.setHasGarage(true);
        assertThat(ids(garage)).as("a PARKING GARAGE is no garage").containsExactly(1L, 8L);

        PropertySearchRequest fireplace = florida();
        fireplace.setHasFireplace(true);
        assertThat(ids(fireplace)).as("a non-functioning fireplace does not count").containsExactly(6L);

        PropertySearchRequest dock = florida();
        dock.setHasDock(true);
        assertThat(ids(dock)).as("a LOADING DOCK is no dock").containsExactly(6L);
    }

    @Test
    @DisplayName("false keeps the properties without the amenity in a county that publishes it, never unknown ones")
    void falseLeavesUnknownPropertiesOut() {
        PropertySearchRequest noPool = florida();
        noPool.setHasPool(false);
        assertThat(ids(noPool)).containsExactly(2L, 4L, 5L, 6L, 7L, 9L, 10L);

        PropertySearchRequest noFireplace = florida();
        noFireplace.setHasFireplace(false);
        // county 32 never publishes fireplaces: 8, 9 and 10 are unknown, not "without"
        assertThat(ids(noFireplace)).containsExactly(1L, 2L, 3L, 4L, 5L, 7L);

        PropertySearchRequest noDock = florida();
        noDock.setHasDock(false);
        noDock.setCountyId(32L);
        assertThat(ids(noDock)).as("a county that never publishes docks has no property without one").isEmpty();
    }

    @Test
    @DisplayName("false trusts only a county where at least 1 % of the properties with features show the amenity")
    void falseNeedsEnoughPropertiesShowingTheAmenity() {
        // county 32: one fireplace among 203 properties with features, under 1 %
        property(11, 32, "FIREPLACE");
        for (long id = 100; id < 300; id++) property(id, 32, "COVERED PATIO");
        amenityIndex.refresh();

        PropertySearchRequest fireplace = florida();
        fireplace.setHasFireplace(true);
        assertThat(ids(fireplace)).as("true still finds the rare one").containsExactly(6L, 11L);

        PropertySearchRequest noFireplace = florida();
        noFireplace.setHasFireplace(false);
        assertThat(ids(noFireplace)).as("the other properties of county 32 are unknown, not without")
            .containsExactly(1L, 2L, 3L, 4L, 5L, 7L);
    }

    @Test
    @DisplayName("Absent is no filter, and amenity filters combine with each other and with the geography filters")
    void filtersCombine() {
        assertThat(ids(florida())).hasSize(10);

        PropertySearchRequest poolAndGarage = florida();
        poolAndGarage.setHasPool(true);
        poolAndGarage.setHasGarage(true);
        assertThat(ids(poolAndGarage)).containsExactly(1L, 8L);

        poolAndGarage.setCountyId(32L);
        assertThat(ids(poolAndGarage)).containsExactly(8L);

        PropertySearchRequest poolWithoutFireplace = florida();
        poolWithoutFireplace.setHasPool(true);
        poolWithoutFireplace.setHasFireplace(false);
        assertThat(ids(poolWithoutFireplace)).containsExactly(1L, 3L);
    }

    @Test
    @DisplayName("A state searched county by county skips the counties that do not publish a filtered amenity")
    void countyByCountySkipsCountiesWithoutTheAmenity() {
        PropertySearchRequest noPool = countOnly(florida());
        noPool.setHasPool(false);
        RecordedStatements.SQL.clear();
        PropertySearchResponse both = search.search(noPool);
        assertThat(both.totalElements()).isEqualTo(7);
        assertThat(both.totalElementsExact()).isTrue();
        // both counties publish pools: each is counted on its own
        assertThat(RecordedStatements.SQL).hasSize(2)
            .allSatisfy(sql -> assertThat(sql).containsPattern(ONE_COUNTY));

        PropertySearchRequest noFireplace = countOnly(florida());
        noFireplace.setHasFireplace(false);
        RecordedStatements.SQL.clear();
        assertThat(search.search(noFireplace).totalElements()).isEqualTo(6);
        // county 32 never publishes fireplaces: only county 31 is left, so the search is a single query
        assertThat(RecordedStatements.SQL).hasSize(1)
            .allSatisfy(sql -> assertThat(sql).doesNotContainPattern(ONE_COUNTY));

        PropertySearchRequest dock = countOnly(florida());
        dock.setHasDock(true);
        RecordedStatements.SQL.clear();
        assertThat(search.search(dock).totalElements()).isEqualTo(1);
        // true is limited to the counties where a property has the amenity: county 32 is not read
        assertThat(RecordedStatements.SQL).hasSize(1)
            .allSatisfy(sql -> assertThat(sql).doesNotContainPattern(ONE_COUNTY));
    }

    @Test
    @DisplayName("Before the index is built, an amenity filter is refused (503); a search without one is not")
    void refusedUntilTheIndexIsBuilt() {
        // as before the first rebuild; the index reads its coverage again at the first search after a rebuild
        jdbc.update("DELETE FROM county_amenity_coverage");
        for (Boolean wanted : new Boolean[] {false, true}) {
            PropertySearchRequest pool = countOnly(florida());
            pool.setHasPool(wanted);
            assertThatThrownBy(() -> search.search(pool))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(refused.getReason()).isEqualTo(PropertySearchServiceImpl.AMENITY_FILTERS_PREPARING);
                });
        }
        assertThat(search.search(countOnly(florida())).totalElements()).isEqualTo(10);
    }

    @Test
    @DisplayName("Batches after a property ID cursor neither repeat nor skip a match")
    void cursorPagingIsStable() {
        PropertySearchRequest noPool = florida();
        noPool.setHasPool(false);
        assertThat(search.findMatchingIds(noPool, 0, 3)).containsExactly(2L, 4L, 5L);
        assertThat(search.findMatchingIds(noPool, 5, 3)).containsExactly(6L, 7L, 9L);
        assertThat(search.findMatchingIds(noPool, 9, 3)).containsExactly(10L);
    }
}
