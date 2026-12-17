package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.PropertyListingsDTO;
import com.geointelli.ai.property.service.entity.ListingStatus;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;
import com.geointelli.ai.property.service.service.PropertyListingService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PropertyListingController.class)
@AutoConfigureMockMvc(addFilters = false)
class PropertyListingControllerTest {

    private static final String URL = "/api/properties/id/{id}/listings";

    @Autowired
    MockMvc mockMvc;

    @MockBean
    PropertyListingService propertyListingService;

    @Test
    @DisplayName("A listed property returns 200 with the current listing, its source and freshness")
    void listed() throws Exception {
        var current = new PropertyListingsDTO.CurrentListing(501L, ListingStatus.FOR_SALE, new BigDecimal("549000.00"),
                null, Instant.parse("2026-11-02T14:00:00Z"), Instant.parse("2026-11-02T14:00:00Z"),
                new PropertyListingsDTO.Source("REALTOR_COM", "Realtor.com", "https://www.realtor.com/x"),
                new PropertyListingsDTO.Freshness(Instant.parse("2026-12-10T08:12:00Z"),
                        Instant.parse("2026-12-14T09:00:00Z")));
        when(propertyListingService.getListings(1201L)).thenReturn(PropertyListingsDTO.listed(1201L, current));

        mockMvc.perform(get(URL, 1201))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId").value(1201))
                .andExpect(jsonPath("$.status").value("LISTED"))
                .andExpect(jsonPath("$.current.listingId").value(501))
                .andExpect(jsonPath("$.current.listingStatus").value("FOR_SALE"))
                .andExpect(jsonPath("$.current.askingPrice").value(549000.00))
                .andExpect(jsonPath("$.current.hoaFeeMonthly").isEmpty())
                .andExpect(jsonPath("$.current.listedAt").value("2026-11-02T14:00:00Z"))
                .andExpect(jsonPath("$.current.source.code").value("REALTOR_COM"))
                .andExpect(jsonPath("$.current.source.name").value("Realtor.com"))
                .andExpect(jsonPath("$.current.source.url").value("https://www.realtor.com/x"))
                .andExpect(jsonPath("$.current.freshness.sourceUpdatedAt").value("2026-12-10T08:12:00Z"))
                .andExpect(jsonPath("$.current.freshness.lastSeenAt").value("2026-12-14T09:00:00Z"));
    }

    @Test
    @DisplayName("A property without a listing returns 200 NO_LISTING with current null")
    void noListing() throws Exception {
        when(propertyListingService.getListings(2040L)).thenReturn(PropertyListingsDTO.noListing(2040L));

        mockMvc.perform(get(URL, 2040))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId").value(2040))
                .andExpect(jsonPath("$.status").value("NO_LISTING"))
                .andExpect(jsonPath("$.current").isEmpty());
    }

    @Test
    @DisplayName("An unknown property returns 404")
    void unknownProperty() throws Exception {
        when(propertyListingService.getListings(999999L))
                .thenThrow(new PropertyNotFoundException("Property not found: 999999"));

        mockMvc.perform(get(URL, 999999))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Property not found: 999999"));
    }

    @Test
    @DisplayName("A non-positive ID returns 400")
    void notPositive() throws Exception {
        when(propertyListingService.getListings(0L))
                .thenThrow(new IllegalArgumentException("id must be positive, got 0"));

        mockMvc.perform(get(URL, 0))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("id must be positive, got 0"));
    }

    @Test
    @DisplayName("A non-numeric ID returns 400 without calling the service")
    void notNumber() throws Exception {
        mockMvc.perform(get(URL, "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("id: invalid value"));
        verify(propertyListingService, never()).getListings(any());
    }

    @Test
    @DisplayName("Missing listing tables return 503 with a plain message")
    void tablesMissing() throws Exception {
        when(propertyListingService.getListings(1201L)).thenThrow(new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "Listing data is not available on this server yet"));

        mockMvc.perform(get(URL, 1201))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("Listing data is not available on this server yet"));
    }
}
