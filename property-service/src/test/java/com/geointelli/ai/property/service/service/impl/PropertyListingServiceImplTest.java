package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.PropertyListingsDTO;
import com.geointelli.ai.property.service.entity.ListingStatus;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;
import com.geointelli.ai.property.service.repository.PropertyListingJdbcRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PropertyListingServiceImplTest {

    @Mock
    PropertyRepository propertyRepository;
    @Mock
    PropertyListingJdbcRepository listingRepository;
    @Mock
    ReferenceDataScopeService scopes;
    @InjectMocks
    PropertyListingServiceImpl service;

    @BeforeEach
    void tablesInstalled() {
        when(scopes.hasTable("listings")).thenReturn(true);
        when(scopes.hasTable("listing_property_matches")).thenReturn(true);
        when(scopes.hasTable("listing_observations")).thenReturn(true);
    }

    private static PropertyListingsDTO.CurrentListing current() {
        return new PropertyListingsDTO.CurrentListing(501L, ListingStatus.FOR_SALE, new BigDecimal("549000.00"),
                null, Instant.parse("2026-11-02T14:00:00Z"), Instant.parse("2026-11-02T14:00:00Z"),
                new PropertyListingsDTO.Source("REALTOR_COM", "Realtor.com listing search", null),
                new PropertyListingsDTO.Freshness(Instant.parse("2026-12-10T08:12:00Z"),
                        Instant.parse("2026-12-14T09:00:00Z")));
    }

    @Test
    @DisplayName("A property with a linked listing is LISTED with that listing")
    void listed() {
        when(propertyRepository.existsById(1201L)).thenReturn(true);
        when(listingRepository.findCurrent(1201L)).thenReturn(Optional.of(current()));

        PropertyListingsDTO result = service.getListings(1201L);

        assertThat(result.propertyId()).isEqualTo(1201L);
        assertThat(result.status()).isEqualTo(PropertyListingsDTO.Status.LISTED);
        assertThat(result.current()).isEqualTo(current());
    }

    @Test
    @DisplayName("A property without a linked listing is NO_LISTING with no current listing")
    void noListing() {
        when(propertyRepository.existsById(2040L)).thenReturn(true);
        when(listingRepository.findCurrent(2040L)).thenReturn(Optional.empty());

        PropertyListingsDTO result = service.getListings(2040L);

        assertThat(result.status()).isEqualTo(PropertyListingsDTO.Status.NO_LISTING);
        assertThat(result.current()).isNull();
    }

    @Test
    @DisplayName("An unknown property is a 404, and no listing is read")
    void unknownProperty() {
        when(propertyRepository.existsById(999999L)).thenReturn(false);

        assertThatThrownBy(() -> service.getListings(999999L))
                .isInstanceOf(PropertyNotFoundException.class)
                .hasMessage("Property not found: 999999");
        verify(listingRepository, never()).findCurrent(anyLong());
    }

    @Test
    @DisplayName("A missing, zero or negative ID is a 400 before any lookup")
    void invalidId() {
        for (Long id : new Long[] { null, 0L, -5L }) {
            assertThatThrownBy(() -> service.getListings(id))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("id must be positive, got " + id);
        }
        verifyNoInteractions(propertyRepository, listingRepository, scopes);
    }

    @Test
    @DisplayName("Without the listings table (V66) the answer is 503, never NO_LISTING")
    void listingsTableMissing() {
        when(propertyRepository.existsById(1201L)).thenReturn(true);
        when(scopes.hasTable("listings")).thenReturn(false);

        assertThatThrownBy(() -> service.getListings(1201L))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getReason()).isEqualTo("Listing data is not available on this server yet");
                });
        verify(listingRepository, never()).findCurrent(anyLong());
    }

    @Test
    @DisplayName("Without the matches table (V70) the answer is 503, never NO_LISTING")
    void matchesTableMissing() {
        when(propertyRepository.existsById(1201L)).thenReturn(true);
        when(scopes.hasTable("listing_property_matches")).thenReturn(false);

        assertThatThrownBy(() -> service.getListings(1201L))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verify(listingRepository, never()).findCurrent(anyLong());
    }

    @Test
    @DisplayName("An unknown property is a 404 even when the listing tables are missing")
    void unknownBeforeTables() {
        when(propertyRepository.existsById(999999L)).thenReturn(false);
        when(scopes.hasTable("listings")).thenReturn(false);

        assertThatThrownBy(() -> service.getListings(999999L)).isInstanceOf(PropertyNotFoundException.class);
    }
}
