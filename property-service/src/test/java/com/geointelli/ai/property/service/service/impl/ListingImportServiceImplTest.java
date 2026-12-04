package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.geointelli.ai.property.service.dto.ListingImportRequest;
import com.geointelli.ai.property.service.dto.ListingImportResultDTO;
import com.geointelli.ai.property.service.dto.ListingRecord;
import com.geointelli.ai.property.service.entity.ListingAuthorizationStatus;
import com.geointelli.ai.property.service.entity.ListingSource;
import com.geointelli.ai.property.service.exception.ListingSourceNotFoundException;
import com.geointelli.ai.property.service.repository.ListingJdbcRepository;
import com.geointelli.ai.property.service.repository.ListingJdbcRepository.Key;
import com.geointelli.ai.property.service.repository.ListingJdbcRepository.Stored;
import com.geointelli.ai.property.service.repository.ListingJdbcRepository.Write;
import com.geointelli.ai.property.service.repository.ListingSourceRepository;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;

/** Validation, source check and counts of the listing import (SCRUM-119), with the database mocked. */
class ListingImportServiceImplTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant COLLECTED = Instant.parse("2026-11-20T08:00:00Z");

    private ListingSourceRepository sources;
    private ListingJdbcRepository listings;
    private ReferenceDataScopeService scopes;
    private ListingSource source;
    private ListingImportServiceImpl service;

    @BeforeEach
    void setUp() {
        sources = mock(ListingSourceRepository.class);
        listings = mock(ListingJdbcRepository.class);
        scopes = mock(ReferenceDataScopeService.class);
        service = new ListingImportServiceImpl(sources, listings, new ListingNormalizationServiceImpl(), scopes,
                JSON, mock(PlatformTransactionManager.class));

        source = new ListingSource();
        source.setCode("REALTOR_COM");
        source.setAuthorizationStatus(ListingAuthorizationStatus.AUTHORIZED);
        when(sources.findByCodeIgnoreCase("REALTOR_COM")).thenReturn(Optional.of(source));
        when(sources.findByCodeIgnoreCase("realtor_com")).thenReturn(Optional.of(source));
        when(scopes.hasTable("listings")).thenReturn(true);
        when(listings.findCountyFips()).thenReturn(Set.of("12086"));
        when(listings.insertImport(any(), anyString())).thenReturn(7L);
    }

    private static ObjectNode home(String propertyId, String listingId) {
        ObjectNode raw = JSON.createObjectNode();
        raw.put("property_id", propertyId);
        raw.put("listing_id", listingId);
        raw.put("status", "for_sale");
        raw.put("list_price", 450000);
        raw.put("last_update_date", "2026-11-18T09:30:00Z");
        raw.putObject("location").putObject("county").put("fips_code", "12086");
        return raw;
    }

    private ListingImportResultDTO run(List<JsonNode> records) {
        return service.importListings(new ListingImportRequest("realtor_com", "f.json", COLLECTED, records), "admin");
    }

    @SuppressWarnings("unchecked")
    private List<Write> written(boolean inserts) {
        ArgumentCaptor<List<Write>> captor = ArgumentCaptor.forClass(List.class);
        if (inserts) {
            verify(listings).insert(eq("REALTOR_COM"), captor.capture(), eq(COLLECTED), eq(7L), any());
        } else {
            verify(listings).update(eq("REALTOR_COM"), captor.capture(), eq(COLLECTED), eq(7L), any());
        }
        return captor.getValue();
    }

    @Test
    @DisplayName("When a file has new homes and bad records, then the homes are created and each bad record counted")
    void whenNewAndBad_thenCreatedAndRejected() {
        List<JsonNode> records = new ArrayList<>();
        records.add(home("1", "11"));
        records.add(home("2", "21"));
        records.add(home(null, "31"));                 // MISSING_PROPERTY_ID
        records.add(home("1", "11"));                  // DUPLICATE_IN_FILE
        records.add(home("4", "41").put("list_price", -5));   // INVALID_PRICE

        ListingImportResultDTO result = run(records);

        assertEquals(7L, result.importId());
        assertEquals("REALTOR_COM", result.sourceCode());
        assertEquals(5, result.read());
        assertEquals(2, result.created());
        assertEquals(3, result.rejected());
        assertEquals(result.read(), result.created() + result.updated() + result.unchanged() + result.older()
                + result.rejected());
        assertEquals(13, result.rejectionCounts().size());
        assertEquals(List.of(2, 3, 4), result.rejections().stream().map(r -> r.index()).toList());
        assertEquals(List.of("MISSING_PROPERTY_ID", "DUPLICATE_IN_FILE", "INVALID_PRICE"),
                result.rejections().stream().map(r -> r.reason()).toList());
        assertEquals("31", result.rejections().get(0).sourceListingId());
        assertEquals(List.of("1", "2"), written(true).stream().map(w -> w.listing().sourcePropertyId()).toList());
        assertTrue(written(false).isEmpty());
    }

    @Test
    @DisplayName("When stored rows exist, then same values are unchanged, new values updated, older ones skipped")
    void whenStored_thenUnchangedUpdatedOlder() {
        // First import to learn the hash of each record
        run(List.of(home("1", "11"), home("2", "21"), home("3", "31")));
        Map<String, String> hashes = new java.util.HashMap<>();
        written(true).forEach(w -> hashes.put(w.listing().sourcePropertyId(), w.contentHash()));

        listings = mock(ListingJdbcRepository.class);
        service = new ListingImportServiceImpl(sources, listings, new ListingNormalizationServiceImpl(), scopes,
                JSON, mock(PlatformTransactionManager.class));
        when(listings.findCountyFips()).thenReturn(Set.of("12086"));
        when(listings.insertImport(any(), anyString())).thenReturn(7L);
        Instant stored = Instant.parse("2026-11-18T09:30:00Z");
        when(listings.findStored(eq("REALTOR_COM"), any())).thenReturn(Map.of(
                new Key("1", "11"), new Stored(101L, stored, hashes.get("1")),
                new Key("2", "21"), new Stored(102L, stored, hashes.get("2")),
                new Key("3", "31"), new Stored(103L, Instant.parse("2026-12-01T00:00:00Z"), "other")));

        ListingImportResultDTO result = run(List.of(
                home("1", "11"),                                   // same values: unchanged
                home("2", "21").put("list_price", 435000),         // changed: updated
                home("3", "31").put("list_price", 1),              // older at the source: skipped
                home("1", "12")));                                 // relisting: created

        assertEquals(1, result.unchanged());
        assertEquals(1, result.updated());
        assertEquals(1, result.older());
        assertEquals(1, result.created());
        List<Write> updates = written(false);
        assertEquals(102L, updates.get(0).id());
        assertEquals("12", written(true).get(0).listing().sourceListingId());
    }

    @Test
    @DisplayName("When the file is empty, then the import is recorded with every count at 0")
    void whenEmpty_thenRecorded() {
        ListingImportResultDTO result = run(List.of());

        assertEquals(0, result.read());
        assertEquals(7L, result.importId());
        assertTrue(result.rejectionCounts().stream().allMatch(c -> c.count() == 0));
        verify(listings).insertImport(any(), anyString());
    }

    @Test
    @DisplayName("When the source is not AUTHORIZED, then 409 and nothing is read or written")
    void whenNotAuthorized_thenConflict() {
        source.setAuthorizationStatus(ListingAuthorizationStatus.PENDING);

        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> run(List.of(home("1", "11"))));

        assertEquals(409, e.getStatusCode().value());
        assertTrue(e.getReason().contains("PENDING"));
        verifyNoInteractions(listings);
    }

    @Test
    @DisplayName("When migration V63 is not applied, then 409")
    void whenNoTable_thenConflict() {
        when(scopes.hasTable("listings")).thenReturn(false);

        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> run(List.of()));
        assertEquals(409, e.getStatusCode().value());
        assertThrows(ResponseStatusException.class, () -> service.find("REALTOR_COM", "1", null, null));
        verifyNoInteractions(listings);
    }

    @Test
    @DisplayName("When the request is invalid, then 400 or 404 before anything is read")
    void whenRequestInvalid_thenRefused() {
        assertThrows(IllegalArgumentException.class, () -> service.importListings(null, "admin"));
        assertThrows(IllegalArgumentException.class, () -> service.importListings(
                new ListingImportRequest("REALTOR_COM", null, null, List.of()), "admin"));
        assertThrows(IllegalArgumentException.class, () -> service.importListings(
                new ListingImportRequest("REALTOR_COM", null, Instant.now().plusSeconds(3600), List.of()), "admin"));
        assertThrows(IllegalArgumentException.class, () -> service.importListings(
                new ListingImportRequest("REALTOR_COM", null, COLLECTED, null), "admin"));
        assertThrows(IllegalArgumentException.class, () -> service.importListings(
                new ListingImportRequest(" ", null, COLLECTED, List.of()), "admin"));
        assertThrows(IllegalArgumentException.class, () -> service.importListings(
                new ListingImportRequest("REALTOR_COM", "x".repeat(201), COLLECTED, List.of()), "admin"));
        List<JsonNode> tooMany = java.util.Collections.nCopies(10_001, JSON.createObjectNode());
        assertThrows(IllegalArgumentException.class, () -> service.importListings(
                new ListingImportRequest("REALTOR_COM", null, COLLECTED, tooMany), "admin"));
        assertThrows(ListingSourceNotFoundException.class, () -> service.importListings(
                new ListingImportRequest("ZILLOW", null, COLLECTED, List.of()), "admin"));
        verifyNoInteractions(listings);
    }

    @Test
    @DisplayName("When reading, then a filter is required, the ZIP has 5 digits and the limit is 1 to 200")
    void whenFind_thenChecked() {
        when(listings.find("REALTOR_COM", "1", null, 50)).thenReturn(List.of());

        assertTrue(service.find("realtor_com", " 1 ", "", null).isEmpty());
        verify(listings).find("REALTOR_COM", "1", null, 50);
        assertThrows(IllegalArgumentException.class, () -> service.find("REALTOR_COM", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> service.find("REALTOR_COM", null, "3313", null));
        assertThrows(IllegalArgumentException.class, () -> service.find("REALTOR_COM", "1", null, 0));
        assertThrows(IllegalArgumentException.class, () -> service.find("REALTOR_COM", "1", null, 201));
        assertThrows(ListingSourceNotFoundException.class, () -> service.find("ZILLOW", "1", null, null));
        verify(listings, never()).find(anyString(), any(), eq("3313"), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("Two records with the same values give the same hash; any change gives another hash")
    void whenSameValues_thenSameHash() {
        run(List.of(home("1", "11"), home("2", "11")));
        List<Write> inserts = written(true);
        ListingRecord first = inserts.get(0).listing();
        assertEquals(64, inserts.get(0).contentHash().length());
        assertTrue(!inserts.get(0).contentHash().equals(inserts.get(1).contentHash()));
        assertNull(first.askingPricePerSqft());
    }
}
