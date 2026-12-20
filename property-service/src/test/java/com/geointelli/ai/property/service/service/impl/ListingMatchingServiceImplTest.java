package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.ListingMatchCoverageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchPageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchRunResultDTO;
import com.geointelli.ai.property.service.entity.ListingMatchMethod;
import com.geointelli.ai.property.service.entity.ListingMatchReason;
import com.geointelli.ai.property.service.entity.ListingMatchStatus;
import com.geointelli.ai.property.service.entity.ListingSource;
import com.geointelli.ai.property.service.exception.ListingSourceNotFoundException;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.AddressCandidate;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.CountyRef;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.GroupCount;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.ListingToMatch;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.MatchRow;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.MatchView;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.ParcelOwner;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.StoredMatch;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.SubdivisionRef;
import com.geointelli.ai.property.service.repository.ListingSourceRepository;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;
import com.geointelli.ai.property.service.service.impl.ListingMatchingServiceImpl.Outcome;

/**
 * The decision steps, the merge with a stored link, the run's selection and checks, and the review and coverage reads
 * of the listing matching (SCRUM-120), with the database mocked.
 */
class ListingMatchingServiceImplTest {

    private static final long MIAMI_DADE = 1L;
    private static final long CAPITOL = 9L;
    private static final String ZIP = "33130";
    private static final Instant UPDATED = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    private ListingMatchJdbcRepository repository;
    private ReferenceDataScopeService scopes;
    private ListingMatchingServiceImpl service;

    @BeforeEach
    void setUp() {
        repository = mock(ListingMatchJdbcRepository.class);
        ListingSourceRepository sources = mock(ListingSourceRepository.class);
        scopes = mock(ReferenceDataScopeService.class);
        service = new ListingMatchingServiceImpl(repository, sources, scopes, new ObjectMapper(),
                mock(PlatformTransactionManager.class));

        ListingSource source = new ListingSource();
        source.setCode("REALTOR_COM");
        when(sources.findByCodeIgnoreCase("realtor_com")).thenReturn(Optional.of(source));
        when(sources.findByCodeIgnoreCase("NOPE")).thenReturn(Optional.empty());
        when(scopes.hasTable(anyString())).thenReturn(true);
        when(repository.hasColumn("properties", "subdivision_id")).thenReturn(true);
        when(repository.countyByFips("12086"))
                .thenReturn(Optional.of(new CountyRef(MIAMI_DADE, "12086", "Miami-Dade", "COUNTY")));
        when(repository.countyByFips("09110")).thenReturn(Optional.of(new CountyRef(CAPITOL, "09110", "Capitol",
                "REGION")));
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** A Miami-Dade listing at this address, without coordinates. */
    private static ListingToMatch listing(String number, String direction, String name, String suffix, String unit,
                                          String zip) {
        return new ListingToMatch(1L, "REALTOR_COM", number, direction, name, suffix, unit, "Miami", zip, null, null,
                "12086", UPDATED);
    }

    private static ListingToMatch withPoint(ListingToMatch l) {
        return new ListingToMatch(l.id(), l.sourceCode(), l.streetNumber(), l.streetDirection(), l.streetName(),
                l.streetSuffix(), l.unit(), l.city(), l.zipCode(), new BigDecimal("25.765"), new BigDecimal("-80.19"),
                l.countyFips(), l.updatedAt());
    }

    private static ListingToMatch inCapitol(ListingToMatch l) {
        return new ListingToMatch(l.id(), l.sourceCode(), l.streetNumber(), l.streetDirection(), l.streetName(),
                l.streetSuffix(), l.unit(), "Farmington", l.zipCode(), l.latitude(), l.longitude(), "09110",
                l.updatedAt());
    }

    private static AddressCandidate address(long propertyId, Long parentId, String prefix, String name, String suffix,
                                            String unit, boolean hasUnits) {
        return new AddressCandidate(propertyId, parentId, MIAMI_DADE, null, "F" + propertyId, prefix, name, suffix,
                null, unit, ZIP, hasUnits);
    }

    private static AddressCandidate inTown(long propertyId, long townId) {
        return new AddressCandidate(propertyId, null, CAPITOL, townId, "T120-100", null, "MAIN", "ST", null, null,
                "06001", false);
    }

    private static ParcelOwner parcel(long propertyId) {
        return new ParcelOwner(propertyId, null, MIAMI_DADE, null);
    }

    private void candidates(int houseNumber, String zip, AddressCandidate... found) {
        when(repository.addressCandidates(MIAMI_DADE, houseNumber, zip)).thenReturn(List.of(found));
    }

    private void parcels(ParcelOwner... owners) {
        when(repository.parcelOwners(any(), any())).thenReturn(List.of(owners));
    }

    private Outcome decide(ListingToMatch listing) {
        return service.decide(listing, new ListingMatchingServiceImpl.Context());
    }

    private static void assertMatched(Outcome outcome, long propertyId, ListingMatchMethod method) {
        assertEquals(ListingMatchStatus.MATCHED, outcome.status(), () -> "outcome " + outcome);
        assertNull(outcome.reason());
        assertEquals(propertyId, outcome.propertyId());
        assertEquals(method, outcome.method());
    }

    private static void assertNotLinked(Outcome outcome, ListingMatchStatus status, ListingMatchReason reason,
                                        List<Long> candidateIds) {
        assertEquals(status, outcome.status(), () -> "outcome " + outcome);
        assertEquals(reason, outcome.reason());
        assertNull(outcome.propertyId());
        assertEquals(candidateIds, outcome.candidates());
    }

    // ------------------------------------------------------------------------------------------------ the decision

    @Test
    @DisplayName("When one property has the address (Miami-Dade 'SW 8 ST' for 'SW 8th St'), then MATCHED by address")
    void whenOneAddress_thenMatchedByAddress() {
        candidates(1000, ZIP,
                address(101, null, "SW", "8", "ST", null, false),
                address(102, null, "NW", "8", "ST", null, false),
                address(103, null, "SW", "18", "ST", null, false));

        assertMatched(decide(listing("1000", "SW", "8th", "St", null, ZIP)), 101, ListingMatchMethod.ADDRESS);
    }

    @Test
    @DisplayName("When Broward stores 'NE 3 STREET' and Palm Beach '8TH', then the listing's ordinal street matches")
    void whenCountyNumberedFormats_thenMatched() {
        candidates(1000, ZIP, address(201, null, "NE", "3", "STREET", null, false));
        assertMatched(decide(listing("1000", "NE", "3rd", "St", null, ZIP)), 201, ListingMatchMethod.ADDRESS);

        candidates(1000, ZIP, address(301, null, "SW", "8TH", "ST", null, false));
        assertMatched(decide(listing("1000", "SW", "8th", "St", null, ZIP)), 301, ListingMatchMethod.ADDRESS);

        candidates(1000, ZIP, address(401, null, null, "OCEAN DRIVE", null, null, false));
        assertMatched(decide(listing("1000", null, "Ocean", "Dr", null, ZIP)), 401, ListingMatchMethod.ADDRESS);
    }

    @Test
    @DisplayName("When the parcel under the point belongs to the property or to its building, then ADDRESS_AND_PARCEL")
    void whenParcelConfirms_thenMatchedByAddressAndParcel() {
        candidates(1000, ZIP, address(101, null, "SW", "8", "ST", null, false));
        parcels(parcel(101));
        assertMatched(decide(withPoint(listing("1000", "SW", "8th", "St", null, ZIP))), 101,
                ListingMatchMethod.ADDRESS_AND_PARCEL);

        candidates(800, ZIP,
                address(800, null, null, "BRICKELL", "AVE", null, true),
                address(802, 800L, null, "BRICKELL", "AVE", "2", false),
                address(803, 800L, null, "BRICKELL", "AVE", "3", false));
        parcels(parcel(800));
        assertMatched(decide(withPoint(listing("800", null, "Brickell", "Avenue", "Apt 2", ZIP))), 802,
                ListingMatchMethod.ADDRESS_AND_PARCEL);
    }

    @Test
    @DisplayName("When several properties have the address and nothing tells them apart, then AMBIGUOUS SEVERAL")
    void whenSeveral_thenAmbiguous() {
        candidates(800, ZIP,
                address(802, 800L, null, "BRICKELL", "AVE", "2", false),
                address(801, 800L, null, "BRICKELL", "AVE", "1", false));

        assertNotLinked(decide(listing("800", null, "Brickell", "Ave", null, ZIP)), ListingMatchStatus.AMBIGUOUS,
                ListingMatchReason.SEVERAL_PROPERTIES, List.of(801L, 802L));
    }

    @Test
    @DisplayName("When several properties have the address and the parcel belongs to one of them, then that one")
    void whenParcelLeavesOne_thenMatched() {
        candidates(1000, ZIP,
                address(101, null, "SW", "8", "ST", null, false),
                address(102, null, "SW", "8", "ST", null, false));
        parcels(parcel(102));

        assertMatched(decide(withPoint(listing("1000", "SW", "8th", "St", null, ZIP))), 102,
                ListingMatchMethod.ADDRESS_AND_PARCEL);
    }

    @Test
    @DisplayName("When the address gives one property and the parcel another, then AMBIGUOUS EVIDENCE_CONFLICT")
    void whenParcelOfAnother_thenEvidenceConflict() {
        candidates(1000, ZIP, address(101, null, "SW", "8", "ST", null, false));
        parcels(parcel(555));

        assertNotLinked(decide(withPoint(listing("1000", "SW", "8th", "St", null, ZIP))),
                ListingMatchStatus.AMBIGUOUS, ListingMatchReason.EVIDENCE_CONFLICT, List.of(101L, 555L));
    }

    @Test
    @DisplayName("When only the parcel under the point gives a property, then AMBIGUOUS PARCEL_ONLY")
    void whenOnlyParcel_thenParcelOnly() {
        candidates(1000, ZIP, address(103, null, "SW", "9", "ST", null, false));
        parcels(parcel(555));

        assertNotLinked(decide(withPoint(listing("1000", "SW", "8th", "St", null, ZIP))),
                ListingMatchStatus.AMBIGUOUS, ListingMatchReason.PARCEL_ONLY, List.of(555L));
    }

    @Test
    @DisplayName("When no property has the address and no parcel is under the point, then UNMATCHED NO_PROPERTY")
    void whenNothing_thenUnmatched() {
        assertNotLinked(decide(withPoint(listing("1000", "SW", "8th", "St", null, ZIP))),
                ListingMatchStatus.UNMATCHED, ListingMatchReason.NO_PROPERTY, List.of());
    }

    @Test
    @DisplayName("When the county is unknown or the listing has no location, then UNRESOLVED with the reason")
    void whenNoCountyOrLocation_thenUnresolved() {
        ListingToMatch l = listing("1000", "SW", "8th", "St", null, ZIP);
        ListingToMatch unknownCounty = new ListingToMatch(1L, "REALTOR_COM", "1000", null, "Main", "St", null, null,
                ZIP, null, null, "99999", UPDATED);
        assertNotLinked(decide(unknownCounty), ListingMatchStatus.UNRESOLVED, ListingMatchReason.COUNTY_NOT_FOUND,
                List.of());
        assertNotLinked(decide(listing(null, null, null, null, null, ZIP)), ListingMatchStatus.UNRESOLVED,
                ListingMatchReason.LISTING_LOCATION_MISSING, List.of());
        assertNotLinked(decide(inCapitol(listing(null, null, null, null, null, null))), ListingMatchStatus.UNRESOLVED,
                ListingMatchReason.TOWN_EVIDENCE_MISSING, List.of());
        assertEquals(ListingMatchStatus.UNMATCHED, decide(l).status());
    }

    @Test
    @DisplayName("When more than 500 properties have the house number (no ZIP), then AMBIGUOUS TOO_MANY, never a link")
    void whenMoreThanCapAddresses_thenTooManyCandidates() {
        // 499 other streets, then "300 PALM AVE" in two cities: the second one is the row past the cap
        List<AddressCandidate> found = new ArrayList<>();
        LongStream.rangeClosed(1, 499).forEach(id -> found.add(address(id, null, null, "OTHER " + id, "ST", null,
                false)));
        found.add(address(500, null, null, "PALM", "AVE", null, false));
        found.add(address(501, null, null, "PALM", "AVE", null, false));
        when(repository.addressCandidates(MIAMI_DADE, 300, null)).thenReturn(found);

        Outcome outcome = decide(listing("300", null, "Palm", "Ave", null, null));

        assertNotLinked(outcome, ListingMatchStatus.AMBIGUOUS, ListingMatchReason.TOO_MANY_CANDIDATES, List.of());
        assertEquals(List.of("address"), outcome.evidence().get("tooManyCandidates"));
        assertEquals(ListingMatchJdbcRepository.MAX_CANDIDATES, outcome.evidence().get("candidateLimit"));

        // exactly the cap: the whole list was read, so the one PALM AVE is linked
        when(repository.addressCandidates(MIAMI_DADE, 300, null)).thenReturn(found.subList(0, 500));
        assertMatched(decide(listing("300", null, "Palm", "Ave", null, null)), 500, ListingMatchMethod.ADDRESS);
    }

    @Test
    @DisplayName("When more than 500 properties own a parcel under the point, then AMBIGUOUS TOO_MANY_CANDIDATES")
    void whenMoreThanCapParcels_thenTooManyCandidates() {
        candidates(1000, ZIP, address(101, null, "SW", "8", "ST", null, false));
        when(repository.parcelOwners(any(), any())).thenReturn(LongStream.rangeClosed(1, 501)
                .mapToObj(ListingMatchingServiceImplTest::parcel).toList());

        Outcome outcome = decide(withPoint(listing("1000", "SW", "8th", "St", null, ZIP)));

        assertNotLinked(outcome, ListingMatchStatus.AMBIGUOUS, ListingMatchReason.TOO_MANY_CANDIDATES, List.of());
        assertEquals(List.of("parcel"), outcome.evidence().get("tooManyCandidates"));
    }

    @Test
    @DisplayName("When a listing without a unit points to a building with units, then SEVERAL_PROPERTIES, not a link")
    void whenBuildingWithUnits_thenSeveralProperties() {
        // building 800 without a unit, its units 801 and 802 at the same address
        candidates(200, ZIP,
                address(800, null, null, "MAIN", "ST", null, true),
                address(801, 800L, null, "MAIN", "ST", "801", false),
                address(802, 800L, null, "MAIN", "ST", "802", false));

        Outcome outcome = decide(listing("200", null, "Main", "St", null, ZIP));
        assertNotLinked(outcome, ListingMatchStatus.AMBIGUOUS, ListingMatchReason.SEVERAL_PROPERTIES, List.of(800L));
        assertEquals(800L, outcome.evidence().get("buildingWithUnits"));

        // the building's own parcel does not make it a link either
        parcels(parcel(800));
        assertNotLinked(decide(withPoint(listing("200", null, "Main", "St", null, ZIP))),
                ListingMatchStatus.AMBIGUOUS, ListingMatchReason.SEVERAL_PROPERTIES, List.of(800L));

        // with its unit, the listing is linked to the unit
        assertMatched(decide(listing("200", null, "Main", "St", "#801", ZIP)), 801, ListingMatchMethod.ADDRESS);
    }

    @Test
    @DisplayName("When the units are at another address, then a listing without a unit still is not linked to them")
    void whenUnitsElsewhere_thenSeveralProperties() {
        candidates(200, ZIP, address(800, null, null, "MAIN", "ST", null, true));
        assertNotLinked(decide(listing("200", null, "Main", "St", null, ZIP)), ListingMatchStatus.AMBIGUOUS,
                ListingMatchReason.SEVERAL_PROPERTIES, List.of(800L));

        candidates(200, ZIP,
                address(800, null, null, "MAIN", "ST", null, true),
                address(900, null, null, "MAIN", "ST", null, false));
        parcels(parcel(800));
        assertNotLinked(decide(withPoint(listing("200", null, "Main", "St", null, ZIP))),
                ListingMatchStatus.AMBIGUOUS, ListingMatchReason.SEVERAL_PROPERTIES, List.of(800L, 900L));
    }

    @Test
    @DisplayName("When a region's candidates are in two towns, then TOWN_CONFLICT; in one town, linked with the town")
    void whenRegion_thenTownDecidesFirst() {
        when(repository.subdivisionsOfCounty(CAPITOL)).thenReturn(List.of(
                new SubdivisionRef(91, CAPITOL, null, "0900302060", "Avon", "TOWN"),
                new SubdivisionRef(92, CAPITOL, null, "0900304300", "Berlin", "TOWN")));
        ListingToMatch l = inCapitol(listing("10", null, "Main", "St", null, "06001"));

        when(repository.addressCandidates(CAPITOL, 10, "06001")).thenReturn(List.of(inTown(12010, 91),
                inTown(12011, 92)));
        assertNotLinked(decide(l), ListingMatchStatus.AMBIGUOUS, ListingMatchReason.TOWN_CONFLICT,
                List.of(12010L, 12011L));

        when(repository.addressCandidates(CAPITOL, 10, "06001")).thenReturn(List.of(inTown(12010, 91)));
        Outcome linked = decide(l);
        assertMatched(linked, 12010, ListingMatchMethod.ADDRESS);
        assertEquals(91L, linked.subdivisionId());
    }

    // ------------------------------------------------------------------------------------------------ the merge

    @Test
    @DisplayName("When new evidence contradicts a link, then CONFLICT: the link, method and matched_at are kept")
    void whenLinkContradicted_thenConflict() {
        Instant linkedAt = Instant.parse("2026-12-02T00:00:00Z");
        StoredMatch before = new StoredMatch(1L, "MATCHED", 101L, null, "ADDRESS", linkedAt, linkedAt);
        Outcome several = Outcome.ambiguous(ListingMatchReason.SEVERAL_PROPERTIES, List.of(101L, 102L),
                Map.of("county", "12086"));

        MatchRow row = service.merge(listing("1000", "SW", "8th", "St", null, ZIP), several, before, NOW);

        assertEquals("CONFLICT", row.status());
        assertEquals("EXISTING_LINK_CONFLICT", row.reason());
        assertEquals(101L, row.propertyId());
        assertEquals("ADDRESS", row.method());
        assertEquals(linkedAt, row.matchedAt());
        assertEquals(List.of(101L, 102L), row.candidatePropertyIds());
        assertTrue(row.evidenceJson().contains("\"latestOutcome\":{\"status\":\"AMBIGUOUS\","
                + "\"reason\":\"SEVERAL_PROPERTIES\",\"propertyId\":null}"), row.evidenceJson());
    }

    @Test
    @DisplayName("When new evidence agrees with a link, or a CONFLICT link, then MATCHED with the first matched_at")
    void whenLinkConfirmed_thenMatchedAtKept() {
        Instant linkedAt = Instant.parse("2026-12-02T00:00:00Z");
        Outcome same = Outcome.matched(101L, null, ListingMatchMethod.ADDRESS_AND_PARCEL, Map.of());
        ListingToMatch l = listing("1000", "SW", "8th", "St", null, ZIP);

        MatchRow kept = service.merge(l, same, new StoredMatch(1L, "CONFLICT", 101L, null, "ADDRESS", linkedAt,
                linkedAt), NOW);
        assertEquals("MATCHED", kept.status());
        assertNull(kept.reason());
        assertEquals(linkedAt, kept.matchedAt());
        assertEquals("ADDRESS_AND_PARCEL", kept.method());

        MatchRow first = service.merge(l, same, new StoredMatch(1L, "AMBIGUOUS", null, null, null, null, linkedAt),
                NOW);
        assertEquals(NOW, first.matchedAt());
        assertEquals(UPDATED, first.listingUpdatedAt());
    }

    // ------------------------------------------------------------------------------------------------ the run

    private static ListingToMatch withoutLocation(long id) {
        return new ListingToMatch(id, "REALTOR_COM", null, null, null, null, null, null, null, null, null, "12086",
                UPDATED);
    }

    @Test
    @DisplayName("When a run stops at maxListings, then it reports the last listing and asks for more")
    void whenRunStopsAtLimit_thenMoreAndLastListing() {
        when(repository.listingsToCheck(null, null, false, false, 0L, 2))
                .thenReturn(List.of(withoutLocation(5), withoutLocation(7)));
        when(repository.moreToCheck(null, null, false, false, 7L)).thenReturn(true);

        ListingMatchRunResultDTO result = service.run(null, null, null, null, null, 2);

        assertEquals(2, result.checked());
        assertEquals(2, result.unresolved());
        assertEquals(0L, result.afterListingId());
        assertEquals(7L, result.lastListingId());
        assertFalse(result.recheckMatched());
        assertFalse(result.recheckUnmatched());
        assertTrue(result.more());
        verify(repository).save(anyList(), any());
    }

    @Test
    @DisplayName("When a recheck continues after a listing id, then the flags and the id reach the selection")
    void whenRecheckWithCursor_thenSelectionAfterIt() {
        when(repository.listingsToCheck("REALTOR_COM", "12086", false, true, 7L, 10))
                .thenReturn(List.of(withoutLocation(9)));

        ListingMatchRunResultDTO result = service.run("realtor_com", "12086", false, true, 7L, 10);

        verify(repository).listingsToCheck("REALTOR_COM", "12086", false, true, 9L, 9);
        assertEquals(1, result.checked());
        assertEquals(7L, result.afterListingId());
        assertEquals(9L, result.lastListingId());
        assertTrue(result.recheckUnmatched());
        // fewer listings than the limit: nothing is waiting
        assertFalse(result.more());
        verify(repository, never()).moreToCheck(any(), any(), anyBoolean(), anyBoolean(), anyLong());
    }

    @Test
    @DisplayName("When nothing is left to check, then checked 0, no last listing, more false")
    void whenNothingToCheck_thenNothing() {
        ListingMatchRunResultDTO result = service.run(null, null, null, null, null, null);

        verify(repository).listingsToCheck(null, null, false, false, 0L, ListingMatchingServiceImpl.BATCH_SIZE);
        assertEquals(0, result.checked());
        assertNull(result.lastListingId());
        assertFalse(result.more());
        verify(repository, never()).save(anyList(), any());
    }

    @Test
    @DisplayName("When a parameter is invalid, then 400; an unknown source 404; a missing migration 409")
    void whenInvalid_thenRefused() {
        assertEquals("afterListingId must be 0 or more", assertThrows(IllegalArgumentException.class,
                () -> service.run(null, null, null, null, -1L, null)).getMessage());
        assertThrows(IllegalArgumentException.class, () -> service.run(null, null, null, null, null, 0));
        assertThrows(IllegalArgumentException.class, () -> service.run(null, null, null, null, null, 50_001));
        assertThrows(IllegalArgumentException.class, () -> service.run(null, "12", null, null, null, null));
        assertThrows(ListingSourceNotFoundException.class, () -> service.run("NOPE", null, null, null, null, null));

        when(scopes.hasTable(ListingMatchingServiceImpl.MATCHES_TABLE)).thenReturn(false);
        ResponseStatusException missing = assertThrows(ResponseStatusException.class,
                () -> service.run(null, null, null, null, null, null));
        assertEquals(HttpStatus.CONFLICT, missing.getStatusCode());
        assertTrue(missing.getReason().contains("V70"));
        verify(repository, never()).listingsToCheck(any(), any(), anyBoolean(), anyBoolean(), anyLong(), anyInt());
    }

    // ------------------------------------------------------------------------------------------------ review, report

    @Test
    @DisplayName("When a stored reason is unknown to this version, then coverage and review still answer, no 400")
    void whenStoredReasonUnknown_thenNoError() {
        when(repository.countsByReason(null, null)).thenReturn(List.of(
                new GroupCount("AMBIGUOUS", "RETIRED_REASON", 3), new GroupCount("UNMATCHED", "NO_PROPERTY", 2)));

        ListingMatchCoverageDTO coverage = service.coverage(null, null);

        assertNull(coverage.byReason().get(0).category());
        assertEquals("NO_PROPERTY_MATCH", coverage.byReason().get(1).category());
        assertEquals(List.of(new ListingMatchCoverageDTO.CategoryCount("NO_PROPERTY_MATCH", 2)),
                coverage.byReasonCategory());

        when(repository.countMatches(any())).thenReturn(1L);
        when(repository.findMatches(any(), anyInt(), anyLong())).thenReturn(List.of(new MatchView(1L, "REALTOR_COM",
                "p", "l", "FOR_SALE", "1 Main St", null, "Miami", ZIP, "12086", "Miami-Dade", "AMBIGUOUS",
                "RETIRED_REASON", null, null, null, null, null, List.of(), "{}", null, NOW)));

        ListingMatchPageDTO page = service.findMatches(null, null, null, null, null, null, null);

        assertEquals("RETIRED_REASON", page.content().get(0).reason());
        assertNull(page.content().get(0).reasonCategory());
        assertEquals(ListingMatchReason.Category.AMBIGUOUS_EVIDENCE,
                ListingMatchingServiceImpl.category("TOO_MANY_CANDIDATES"));
    }
}
