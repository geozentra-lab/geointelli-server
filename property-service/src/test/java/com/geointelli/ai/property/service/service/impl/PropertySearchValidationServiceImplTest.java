package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.enums.PlaceType;
import com.geointelli.ai.property.service.repository.PlaceSearchReader;
import com.geointelli.ai.property.service.service.AmenityCoverageService;
import com.geointelli.ai.property.service.service.LocationService;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

/** Ensures saved definitions and direct searches use the same field, range and geography validation. */
class PropertySearchValidationServiceImplTest {
    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private final PropertySearchValidationServiceImpl validation = new PropertySearchValidationServiceImpl(FACTORY.getValidator());

    @AfterAll
    static void cleanup() { FACTORY.close(); }

    @Test
    void emptyFiltersAreAValidAllPropertiesSearch() {
        assertDoesNotThrow(() -> validation.validate(new PropertySearchRequest()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "bedrooms", "bathrooms", "livingAreaSqft", "lotSize", "yearBuilt"})
    void acceptsTheExistingSortFields(String field) {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setSortBy(field);
        request.setDirection("DESC");
        assertDoesNotThrow(() -> validation.validate(request));
    }

    @Test
    void rejectsUnsupportedSortingAndNullRequest() {
        assertThrows(IllegalArgumentException.class, () -> validation.validate(null));
        PropertySearchRequest request = new PropertySearchRequest();
        request.setSortBy("unknown");
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
        request.setSortBy("id");
        request.setDirection("invalid");
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
    }

    @Test
    void rejectsInvalidBeanFieldsAndPagingIncludingOverflow() {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setCountyId(-1L);
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
        request.setCountyId(null);
        request.setState("s".repeat(101));
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
        request.setState(null);
        request.setSize(101);
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
        request.setSize(100);
        request.setPage(Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
    }

    @Test
    void rejectsReversedAndNegativeRanges() {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setMinBedrooms(BigDecimal.valueOf(4));
        request.setMaxBedrooms(BigDecimal.valueOf(3));
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
        request.setMaxBedrooms(null);
        request.setMinBedrooms(BigDecimal.valueOf(-1));
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
        request.setMinBedrooms(null);
        request.setMinYearBuilt(2020);
        request.setMaxYearBuilt(1990);
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
    }

    @Test
    void priceRangeIsInclusiveAndRefusesReversedOrNegativeValues() {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setMinPrice(new BigDecimal("500000"));
        request.setMaxPrice(new BigDecimal("300000"));
        assertEquals("Invalid price range: require 0 <= minimum <= maximum",
            assertThrows(IllegalArgumentException.class, () -> validation.validate(request)).getMessage());
        request.setMaxPrice(new BigDecimal("500000.00"));
        assertDoesNotThrow(() -> validation.validate(request), "min = max is a valid one-price range");
        request.setMinPrice(BigDecimal.ZERO);
        request.setMaxPrice(BigDecimal.ZERO);
        assertDoesNotThrow(() -> validation.validate(request), "0 is allowed on both ends");
        request.setMaxPrice(null);
        assertDoesNotThrow(() -> validation.validate(request), "a lower bound alone is valid");
        request.setMinPrice(null);
        request.setMaxPrice(new BigDecimal("450000"));
        assertDoesNotThrow(() -> validation.validate(request), "an upper bound alone is valid");

        request.setMaxPrice(null);
        request.setMinPrice(new BigDecimal("-1"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> validation.validate(request)).getMessage()
            .startsWith("minPrice: "));
        request.setMinPrice(null);
        request.setMaxPrice(new BigDecimal("-0.01"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> validation.validate(request)).getMessage()
            .startsWith("maxPrice: "));
    }

    @Test
    void reversedPriceRangeIsRefusedBeforeTouchingTheDatabase() {
        EntityManager entityManager = mock(EntityManager.class);
        PropertySearchServiceImpl service = new PropertySearchServiceImpl(entityManager, validation,
            mock(LocationService.class), mock(PlaceSearchReader.class), mock(AmenityCoverageService.class));
        PropertySearchRequest request = new PropertySearchRequest();
        request.setState("FL");
        request.setMinPrice(new BigDecimal("500000"));
        request.setMaxPrice(new BigDecimal("300000"));
        assertThrows(IllegalArgumentException.class, () -> service.search(request));
        assertThrows(IllegalArgumentException.class, () -> service.findMatchingIds(request, 0, 100));
        verifyNoInteractions(entityManager);
    }

    @Test
    void boundingBoxRequiresAllCoordinatesAndValidBounds() {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setMinLon(new BigDecimal("-80"));
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
        request.setMaxLon(new BigDecimal("-79"));
        request.setMinLat(new BigDecimal("25"));
        request.setMaxLat(new BigDecimal("26"));
        assertDoesNotThrow(() -> validation.validate(request));
        request.setMaxLon(new BigDecimal("-80"));
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
        request.setMaxLon(new BigDecimal("181"));
        assertThrows(IllegalArgumentException.class, () -> validation.validate(request));
    }

    @Test
    void ordinarySearchValidatesBeforeTouchingTheDatabase() {
        EntityManager entityManager = mock(EntityManager.class);
        PropertySearchServiceImpl service = new PropertySearchServiceImpl(entityManager, validation,
            mock(LocationService.class), mock(PlaceSearchReader.class), mock(AmenityCoverageService.class));
        PropertySearchRequest request = new PropertySearchRequest();
        request.setMinLotSize(BigDecimal.TEN);
        request.setMaxLotSize(BigDecimal.ONE);
        assertThrows(IllegalArgumentException.class, () -> service.search(request));
        verifyNoInteractions(entityManager);
    }

    private static PropertySearchRequest place(String type, String id) {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setPlaceType(type);
        request.setPlaceId(id);
        return request;
    }

    @Test
    void placeTypeAndIdComeTogetherWithTheTypesFormat() {
        assertDoesNotThrow(() -> validation.validate(place("county", "12086")));
        assertDoesNotThrow(() -> validation.validate(place("STATE", "fl")));
        assertDoesNotThrow(() -> validation.validate(place("CITY", "1245000")));
        assertDoesNotThrow(() -> validation.validate(place("ZIP", "33139")));
        assertDoesNotThrow(() -> validation.validate(place("NEIGHBORHOOD", "33")));
        assertEquals("placeType and placeId must be given together",
            assertThrows(IllegalArgumentException.class, () -> validation.validate(place("ZIP", null))).getMessage());
        assertEquals("placeType and placeId must be given together",
            assertThrows(IllegalArgumentException.class, () -> validation.validate(place(" ", "33139"))).getMessage());
        assertEquals("placeType must be STATE, COUNTY, CITY, ZIP or NEIGHBORHOOD",
            assertThrows(IllegalArgumentException.class, () -> validation.validate(place("TRACT", "1"))).getMessage());
        assertEquals("placeId of a COUNTY must be a five-digit county FIPS code, e.g. 12086",
            assertThrows(IllegalArgumentException.class, () -> validation.validate(place("COUNTY", "Orange")))
                .getMessage());
        assertThrows(IllegalArgumentException.class, () -> validation.validate(place("CITY", "12450")));
        assertThrows(IllegalArgumentException.class, () -> validation.validate(place("NEIGHBORHOOD", "0")));
        assertThrows(IllegalArgumentException.class, () -> validation.validate(place("STATE", "Florida")));
    }

    @Test
    void unknownOrNotLoadedPlaceIsRefusedBeforeTouchingTheDatabase() {
        EntityManager entityManager = mock(EntityManager.class);
        LocationService locations = mock(LocationService.class);
        PlaceSearchReader places = mock(PlaceSearchReader.class);
        PropertySearchServiceImpl service = new PropertySearchServiceImpl(entityManager, validation, locations, places,
            mock(AmenityCoverageService.class));
        when(places.countyId("99999")).thenReturn(Optional.empty());
        when(places.hasTable("zcta_boundaries")).thenReturn(true);
        when(places.outline(PlaceType.ZIP, "99999")).thenReturn(Optional.empty());
        when(places.hasTable("neighborhood_boundaries")).thenReturn(false);
        when(locations.requireState("ZZ")).thenThrow(new IllegalArgumentException("Unknown state: ZZ"));

        assertEquals("Unknown county: 99999", assertThrows(IllegalArgumentException.class,
            () -> service.search(place("COUNTY", "99999"))).getMessage());
        assertEquals("Unknown ZIP code area: 99999", assertThrows(IllegalArgumentException.class,
            () -> service.search(place("ZIP", "99999"))).getMessage());
        assertEquals("No neighborhoods are loaded on this server", assertThrows(IllegalArgumentException.class,
            () -> service.search(place("NEIGHBORHOOD", "5"))).getMessage());
        assertEquals("Unknown state: ZZ", assertThrows(IllegalArgumentException.class,
            () -> service.search(place("state", "zz"))).getMessage());
        verify(places, never()).outline(eq(PlaceType.NEIGHBORHOOD), any());
        verifyNoInteractions(entityManager);
        // background runs (saved searches, alerts) match nothing instead of failing
        assertEquals(List.of(), service.findMatchingIds(place("COUNTY", "99999"), 0, 100));
        verifyNoInteractions(entityManager);
    }

    @Test
    void listingPriceRangeIsInclusiveAndRefusesReversedOrNegativeValues() {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setMinListPrice(new BigDecimal("500000"));
        request.setMaxListPrice(new BigDecimal("300000"));
        assertEquals("Invalid listing price range: require 0 <= minimum <= maximum",
            assertThrows(IllegalArgumentException.class, () -> validation.validate(request)).getMessage());
        request.setMaxListPrice(new BigDecimal("500000.00"));
        assertDoesNotThrow(() -> validation.validate(request), "min = max is a valid one-price range");
        request.setMaxListPrice(null);
        assertDoesNotThrow(() -> validation.validate(request), "a lower bound alone is valid");

        request.setMinListPrice(new BigDecimal("-1"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> validation.validate(request)).getMessage()
            .startsWith("minListPrice: "));
        request.setMinListPrice(null);
        request.setMaxListPrice(new BigDecimal("-0.01"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> validation.validate(request)).getMessage()
            .startsWith("maxListPrice: "));
    }

    @Test
    void listingStatusesMustBeStoredStatusesInAnyCase() {
        PropertySearchRequest request = new PropertySearchRequest();
        request.setListingStatus(List.of("FOR_SALE", "pending", " Sold ", "OFF_MARKET", "other"));
        assertDoesNotThrow(() -> validation.validate(request));
        request.setListingStatus(List.of());
        assertDoesNotThrow(() -> validation.validate(request), "an empty list is no filter");

        for (List<String> invalid : List.of(List.of("FOR_RENT"), List.of("FOR_SALE", "ACTIVE"), List.of(""),
                Arrays.asList("FOR_SALE", null))) {
            request.setListingStatus(invalid);
            assertEquals("listingStatus must be FOR_SALE, PENDING, SOLD, OFF_MARKET or OTHER",
                assertThrows(IllegalArgumentException.class, () -> validation.validate(request)).getMessage(),
                invalid.toString());
        }
        request.setListingStatus(List.of("FOR_SALE", "PENDING", "SOLD", "OFF_MARKET", "OTHER", "FOR_SALE"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> validation.validate(request)).getMessage()
            .startsWith("listingStatus: "), "more than 5 statuses");
    }

    @Test
    void invalidListingFiltersAreRefusedBeforeTouchingTheDatabase() {
        EntityManager entityManager = mock(EntityManager.class);
        PropertySearchServiceImpl service = new PropertySearchServiceImpl(entityManager, validation,
            mock(LocationService.class), mock(PlaceSearchReader.class), mock(AmenityCoverageService.class));
        PropertySearchRequest request = new PropertySearchRequest();
        request.setState("FL");
        request.setListingStatus(List.of("FOR_RENT"));
        assertThrows(IllegalArgumentException.class, () -> service.search(request));
        assertThrows(IllegalArgumentException.class, () -> service.findMatchingIds(request, 0, 100));
        request.setListingStatus(null);
        request.setMinListPrice(new BigDecimal("2"));
        request.setMaxListPrice(new BigDecimal("1"));
        assertThrows(IllegalArgumentException.class, () -> service.search(request));
        verifyNoInteractions(entityManager);
    }
}
