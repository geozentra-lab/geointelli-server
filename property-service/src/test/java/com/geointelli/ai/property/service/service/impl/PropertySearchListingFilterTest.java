package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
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
 * The listing filters of the property search, run by the real Criteria queries on an in-memory H2
 * database: only the current listing of a property is tested (latest listing date, then latest change at the source,
 * then highest id, among MATCHED listings of an authorized source), a property is returned once however many listings
 * it has, and the filters combine with the geography filters.
 */
@DataJpaTest(showSql = false, properties = {
    "spring.datasource.url=jdbc:h2:mem:property-search-listing;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false",
    "spring.jpa.properties.hibernate.session_factory.statement_inspector="
        + "com.geointelli.ai.property.service.service.impl.RecordedStatements"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({PropertySearchServiceImpl.class, AmenityCoverageServiceImpl.class, JdbcAmenityCoverageReader.class})
class PropertySearchListingFilterTest {

    /** A query over the state's county list: the single query. */
    private static final String IN_COUNTIES = "\\w+\\.county_id in ?\\(";
    /** A query over one county: the search county by county. */
    private static final String ONE_COUNTY = "\\w+\\.county_id ?= ?\\?";
    private static final String AUTHORIZED = "REALTOR_COM";
    private static final String PENDING_SOURCE = "OTHER_FEED";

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
        jdbc.execute("CREATE TABLE IF NOT EXISTS listings(id BIGINT PRIMARY KEY, source_code VARCHAR(64), "
            + "source_listing_id VARCHAR(40), listing_status VARCHAR(16), asking_price NUMERIC(14, 2), "
            + "listed_at TIMESTAMP WITH TIME ZONE, source_updated_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS listing_property_matches(listing_id BIGINT PRIMARY KEY, "
            + "status VARCHAR(16), property_id BIGINT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS listing_observations(id BIGINT PRIMARY KEY, listing_id BIGINT, "
            + "asking_price NUMERIC(14, 2))");
        jdbc.update("INSERT INTO states VALUES(1, 'FL', 'Florida')");
        jdbc.update("INSERT INTO counties VALUES(31, 'Miami-Dade', 1)");
        jdbc.update("INSERT INTO counties VALUES(32, 'Broward', 1)");
        jdbc.update("INSERT INTO listing_sources VALUES(1, ?, 'AUTHORIZED')", AUTHORIZED);
        jdbc.update("INSERT INTO listing_sources VALUES(2, ?, 'PENDING')", PENDING_SOURCE);
        StateDTO florida = new StateDTO();
        florida.setId(1L);
        florida.setCode("FL");
        florida.setName("Florida");
        when(locationService.requireState("fl")).thenReturn(florida);
        when(places.countyIdsOfState(1L)).thenReturn(List.of(31L, 32L));

        for (long id = 1; id <= 9; id++) property(id, 31);
        property(10, 32);
        property(11, 32);

        // 1: for sale, asked 400,000 first, now 350,000: reduced
        listing(11, 1, "FOR_SALE", "350000", "2026-03-01", null);
        observations(11, "400000", "350000");
        // 2: an old sold listing (itself reduced) and a newer listing for sale, current, with a single price
        listing(21, 2, "SOLD", "280000", "2024-01-10", "2024-06-01");
        observations(21, "300000", "280000");
        listing(22, 2, "FOR_SALE", "450000", "2026-02-01", null);
        observations(22, "450000");
        // 3: pending, the source gives no asking price
        listing(31, 3, "PENDING", null, "2026-01-05", null);
        observations(31, (String) null);
        // 4: a listing of a source that is not authorized: never read
        listing(41, 4, PENDING_SOURCE, "FOR_SALE", "300000", "2026-01-05", null, "MATCHED", "L41");
        // 5: a listing not clearly linked to the property: never read
        listing(51, 5, AUTHORIZED, "FOR_SALE", "320000", "2026-01-05", null, "AMBIGUOUS", "L51");
        // 6: a record of a home never listed at the source (empty listing id): not a listing
        listing(61, 6, AUTHORIZED, "OFF_MARKET", "200000", "2026-01-05", null, "MATCHED", "");
        // 7: no listing at all
        // 8: no listing date on either: the latest change at the source decides, so the sold listing is current
        listing(81, 8, "SOLD", "500000", null, "2026-05-01");
        listing(82, 8, "FOR_SALE", "310000", null, "2025-05-01");
        // 9: a known listing date comes before a missing one, however old
        listing(91, 9, "OFF_MARKET", "260000", null, "2026-06-01");
        listing(92, 9, "FOR_SALE", "270000", "2020-01-01", null);
        // 10: asked 480,000 first, then 520,000, now 500,000: above the first price, so not reduced
        listing(101, 10, "FOR_SALE", "500000.00", "2026-04-01", null);
        observations(101, "480000", "520000", "500000");
        // 11: first observation without a price, then 310,000, now 299,999.99: reduced
        listing(111, 11, "OTHER", "299999.99", "2026-04-01", null);
        observations(111, null, "310000", "299999.99");
    }

    private void property(long id, long county) {
        jdbc.update("INSERT INTO properties VALUES(?, ?)", id, county);
        jdbc.update("INSERT INTO addresses VALUES(?, ?)", id, id);
    }

    /** A real listing of the authorized source, linked to the property. */
    private void listing(long id, long property, String status, String price, String listedOn, String updatedOn) {
        listing(id, property, AUTHORIZED, status, price, listedOn, updatedOn, "MATCHED", "L" + id);
    }

    private void listing(long id, long property, String source, String status, String price, String listedOn,
            String updatedOn, String matchStatus, String sourceListingId) {
        jdbc.update("INSERT INTO listings VALUES(?, ?, ?, ?, ?, ?, ?)", id, source, sourceListingId, status,
            price == null ? null : new BigDecimal(price), timestamp(listedOn), timestamp(updatedOn));
        jdbc.update("INSERT INTO listing_property_matches VALUES(?, ?, ?)", id, matchStatus, property);
    }

    /** The listing's observed asking prices, oldest first. */
    private void observations(long listing, String... prices) {
        for (int i = 0; i < prices.length; i++) {
            jdbc.update("INSERT INTO listing_observations VALUES(?, ?, ?)", listing * 10 + i, listing,
                prices[i] == null ? null : new BigDecimal(prices[i]));
        }
    }

    private static Timestamp timestamp(String day) {
        return day == null ? null : Timestamp.from(Instant.parse(day + "T12:00:00Z"));
    }

    private static PropertySearchRequest florida() {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setState("fl");
        return request;
    }

    private static PropertySearchRequest statuses(String... statuses) {
        PropertySearchRequest request = florida();
        request.setListingStatus(List.of(statuses));
        return request;
    }

    private static PropertySearchRequest listPrice(String min, String max) {
        PropertySearchRequest request = florida();
        request.setMinListPrice(min == null ? null : new BigDecimal(min));
        request.setMaxListPrice(max == null ? null : new BigDecimal(max));
        return request;
    }

    private List<Long> ids(PropertySearchRequest request) {
        return search.findMatchingIds(request, 0, 100);
    }

    @Test
    @DisplayName("Only the current listing's status counts: an older listing never makes a property match")
    void statusIsTheCurrentListings() {
        assertThat(ids(statuses("FOR_SALE"))).containsExactly(1L, 2L, 9L, 10L);
        assertThat(ids(statuses("SOLD"))).containsExactly(8L);
        assertThat(ids(statuses("PENDING"))).containsExactly(3L);
        assertThat(ids(statuses("OFF_MARKET"))).isEmpty();
        assertThat(ids(statuses("OTHER"))).containsExactly(11L);
        assertThat(ids(statuses("for_sale", " Pending "))).containsExactly(1L, 2L, 3L, 9L, 10L);
    }

    @Test
    @DisplayName("Listings of an unauthorized source, not MATCHED, or never listed are not listings")
    void onlyLinkedListingsOfAnAuthorizedSourceCount() {
        assertThat(ids(statuses("FOR_SALE", "PENDING", "SOLD", "OFF_MARKET", "OTHER")))
            .containsExactly(1L, 2L, 3L, 8L, 9L, 10L, 11L)
            .doesNotContain(4L, 5L, 6L, 7L);
    }

    @Test
    @DisplayName("The asking price range is inclusive; a listing without an asking price never matches")
    void listPriceRangeIsInclusive() {
        assertThat(ids(listPrice("300000", "500000"))).containsExactly(1L, 2L, 8L, 10L);
        assertThat(ids(listPrice(null, "300000"))).containsExactly(9L, 11L);
        assertThat(ids(listPrice("299999.99", "299999.99"))).containsExactly(11L);
        assertThat(ids(listPrice("0", null))).containsExactly(1L, 2L, 8L, 9L, 10L, 11L);
        assertThat(ids(listPrice("900000", null))).isEmpty();
    }

    @Test
    @DisplayName("Price reduced: the current listing asks less than its own first known asking price")
    void priceReducedComparesWithTheFirstKnownPrice() {
        PropertySearchRequest reduced = florida();
        reduced.setPriceReduced(true);
        // 2's older listing was reduced, but not its current one; 10 is above its first price (480,000)
        assertThat(ids(reduced)).containsExactly(1L, 11L);

        reduced.setPriceReduced(false);
        assertThat(ids(reduced)).as("false is no filter").hasSize(11);
    }

    @Test
    @DisplayName("Listing filters combine with each other and with the geography filters")
    void filtersCombine() {
        PropertySearchRequest request = statuses("FOR_SALE");
        request.setMinListPrice(new BigDecimal("400000"));
        assertThat(ids(request)).containsExactly(2L, 10L);

        request.setCountyId(32L);
        assertThat(ids(request)).containsExactly(10L);

        PropertySearchRequest reducedForSale = statuses("FOR_SALE");
        reducedForSale.setPriceReduced(true);
        assertThat(ids(reducedForSale)).containsExactly(1L);

        assertThat(ids(florida())).as("without a listing filter every property is found").hasSize(11);
    }

    @Test
    @DisplayName("A property with several listings is counted once, and a whole state runs as one query")
    void wholeStateByListingRunsAsOneQueryWithoutDuplicates() {
        PropertySearchRequest request = statuses("FOR_SALE", "SOLD");
        request.setPage(1);
        request.setSize(100); // past the matches: only the count runs

        RecordedStatements.SQL.clear();
        PropertySearchResponse response = search.search(request);

        // 2 and 8 have two listings each, and are counted once
        assertThat(response.totalElements()).isEqualTo(5);
        assertThat(response.totalElementsExact()).isTrue();
        assertThat(response.content()).isEmpty();
        // the listing tables are checked first, then the search is one query
        assertThat(RecordedStatements.SQL).filteredOn(sql -> sql.contains("information_schema")).hasSize(2);
        assertThat(RecordedStatements.SQL).filteredOn(sql -> !sql.contains("information_schema")).hasSize(1)
            .allSatisfy(sql -> assertThat(sql).containsPattern(IN_COUNTIES).doesNotContainPattern(ONE_COUNTY));
    }

    @Test
    @DisplayName("Batches after a property ID cursor neither repeat nor skip a match")
    void cursorPagingIsStable() {
        PropertySearchRequest request = statuses("FOR_SALE", "PENDING", "SOLD", "OTHER");
        assertThat(search.findMatchingIds(request, 0, 3)).containsExactly(1L, 2L, 3L);
        assertThat(search.findMatchingIds(request, 3, 3)).containsExactly(8L, 9L, 10L);
        assertThat(search.findMatchingIds(request, 10, 3)).containsExactly(11L);
    }
}
