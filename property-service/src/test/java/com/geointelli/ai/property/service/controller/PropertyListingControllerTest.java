package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.PageResponse;
import com.geointelli.ai.property.service.dto.PropertyListingsDTO;
import com.geointelli.ai.property.service.entity.ListingStatus;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;
import com.geointelli.ai.property.service.service.PropertyListingService;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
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
import java.util.List;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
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

    private static final PageResponse<PropertyListingsDTO.HistoryEntry> EMPTY =
            new PageResponse<>(List.of(), 0, 20, 0, 0, true, true);

    private static final String URL = "/api/properties/id/{id}/listings";
    private static final String PAGE =
            "https://www.realtor.com/realestateandhomes-detail/123-Example-St_Miami_FL_33131_M00000-00000";

    @Autowired
    MockMvc mockMvc;

    @MockBean
    PropertyListingService propertyListingService;

    @Test
    @DisplayName("A listed property returns 200 with the current listing, its source and freshness")
    void listed() throws Exception {
        var current = new PropertyListingsDTO.CurrentListing(501L, ListingStatus.FOR_SALE, new BigDecimal("549000.00"),
                null, Instant.parse("2026-11-02T14:00:00Z"), Instant.parse("2026-11-02T14:00:00Z"),
                new PropertyListingsDTO.Source("REALTOR_COM", "Realtor.com listing search", PAGE),
                new PropertyListingsDTO.Freshness(Instant.parse("2026-12-10T08:12:00Z"),
                        Instant.parse("2026-12-14T09:00:00Z")));
        when(propertyListingService.getListings(1201L, null, null)).thenReturn(PropertyListingsDTO.listed(1201L, current, EMPTY));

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
                .andExpect(jsonPath("$.current.source.name").value("Realtor.com listing search"))
                .andExpect(jsonPath("$.current.source.url").value(PAGE))
                .andExpect(jsonPath("$.current.freshness.sourceUpdatedAt").value("2026-12-10T08:12:00Z"))
                .andExpect(jsonPath("$.current.freshness.lastSeenAt").value("2026-12-14T09:00:00Z"));
    }

    @Test
    @DisplayName("A listing whose source gives no page returns source.url null")
    void listedWithoutPage() throws Exception {
        var current = new PropertyListingsDTO.CurrentListing(502L, ListingStatus.SOLD, null, null, null, null,
                new PropertyListingsDTO.Source("REALTOR_COM", "Realtor.com listing search", null),
                new PropertyListingsDTO.Freshness(null, Instant.parse("2026-12-14T09:00:00Z")));
        when(propertyListingService.getListings(1202L, null, null)).thenReturn(PropertyListingsDTO.listed(1202L, current, EMPTY));

        mockMvc.perform(get(URL, 1202))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LISTED"))
                .andExpect(jsonPath("$.current.listingStatus").value("SOLD"))
                .andExpect(jsonPath("$.current.source.url").isEmpty())
                .andExpect(jsonPath("$.current.listedAt").isEmpty());
    }

    @Test
    @DisplayName("The documented listing statuses are the five the listings table allows, never FOR_RENT")
    @SuppressWarnings("rawtypes")
    void documentedListingStatuses() {
        Map<String, Schema> schemas = ModelConverters.getInstance().readAll(PropertyListingsDTO.CurrentListing.class);

        Schema<?> listingStatus = (Schema<?>) schemas.get("CurrentListing").getProperties().get("listingStatus");

        assertThat(listingStatus.getEnum()).map(String::valueOf)
                .containsExactly("FOR_SALE", "PENDING", "SOLD", "OFF_MARKET", "OTHER");
    }

    @Test
    @DisplayName("A property without a listing returns 200 NO_LISTING with current null")
    void noListing() throws Exception {
        when(propertyListingService.getListings(2040L, null, null)).thenReturn(PropertyListingsDTO.noListing(2040L, EMPTY));

        mockMvc.perform(get(URL, 2040))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId").value(2040))
                .andExpect(jsonPath("$.status").value("NO_LISTING"))
                .andExpect(jsonPath("$.current").isEmpty());
    }

    @Test
    @DisplayName("An unknown property returns 404")
    void unknownProperty() throws Exception {
        when(propertyListingService.getListings(999999L, null, null))
                .thenThrow(new PropertyNotFoundException("Property not found: 999999"));

        mockMvc.perform(get(URL, 999999))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Property not found: 999999"));
    }

    @Test
    @DisplayName("A non-positive ID returns 400")
    void notPositive() throws Exception {
        when(propertyListingService.getListings(0L, null, null))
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
        verify(propertyListingService, never()).getListings(any(), any(), any());
    }

    @Test
    @DisplayName("Missing listing tables return 503 with a plain message")
    void tablesMissing() throws Exception {
        when(propertyListingService.getListings(1201L, null, null)).thenThrow(new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "Listing data is not available on this server yet"));

        mockMvc.perform(get(URL, 1201))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("Listing data is not available on this server yet"));
    }
}
