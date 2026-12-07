package com.geointelli.ai.property.service.controller;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import com.geointelli.ai.property.service.dto.BoundariesGeoJsonDTO;
import com.geointelli.ai.property.service.service.LocationService;

/** The boundary endpoints of SCRUM-208: GeoJSON with ETag and cache period, 304 for a current copy, 400 for a bad state. */
@WebMvcTest(LocationController.class)
@AutoConfigureMockMvc(addFilters = false)
class LocationControllerTest {

    private static final String GEO_JSON = "{\"type\":\"FeatureCollection\",\"features\":[]}";
    private static final String ETAG = "\"0123456789abcdef0123456789abcdef\"";

    @Autowired
    MockMvc mockMvc;

    @MockBean
    LocationService locationService;

    @Test
    @DisplayName("State boundaries: 200 GeoJSON with its ETag, kept privately for an hour")
    void stateBoundaries() throws Exception {
        when(locationService.getStateBoundaries()).thenReturn(new BoundariesGeoJsonDTO(GEO_JSON, ETAG));

        mockMvc.perform(get("/api/locations/states/boundaries"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/geo+json"))
                .andExpect(header().string("ETag", ETAG))
                .andExpect(header().string("Cache-Control", "max-age=3600, private"))
                .andExpect(content().string(GEO_JSON));
    }

    @Test
    @DisplayName("State boundaries: 304 without body when the copy is current, 200 when it is not")
    void stateBoundariesNotModified() throws Exception {
        when(locationService.getStateBoundaries()).thenReturn(new BoundariesGeoJsonDTO(GEO_JSON, ETAG));

        mockMvc.perform(get("/api/locations/states/boundaries").header("If-None-Match", ETAG))
                .andExpect(status().isNotModified())
                .andExpect(header().string("ETag", ETAG))
                .andExpect(content().string(""));
        mockMvc.perform(get("/api/locations/states/boundaries").header("If-None-Match", "\"older\""))
                .andExpect(status().isOk())
                .andExpect(content().string(GEO_JSON));
    }

    @Test
    @DisplayName("County boundaries: 200 for the state, 304 for a current copy")
    void countyBoundaries() throws Exception {
        when(locationService.getCountyBoundaries("fl")).thenReturn(new BoundariesGeoJsonDTO(GEO_JSON, ETAG));

        mockMvc.perform(get("/api/locations/counties/boundaries").param("state", "fl"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/geo+json"))
                .andExpect(header().string("ETag", ETAG))
                .andExpect(header().string("Cache-Control", "max-age=3600, private"));
        mockMvc.perform(get("/api/locations/counties/boundaries").param("state", "fl").header("If-None-Match", ETAG))
                .andExpect(status().isNotModified());
    }

    @Test
    @DisplayName("County boundaries: 400 for an unknown or blank state")
    void countyBoundariesBadState() throws Exception {
        when(locationService.getCountyBoundaries("ZZ")).thenThrow(new IllegalArgumentException("Unknown state: ZZ"));
        when(locationService.getCountyBoundaries(" "))
                .thenThrow(new IllegalArgumentException("state must not be blank"));

        mockMvc.perform(get("/api/locations/counties/boundaries").param("state", "ZZ"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Unknown state: ZZ"));
        mockMvc.perform(get("/api/locations/counties/boundaries").param("state", " "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("state must not be blank"));
    }

    @Test
    @DisplayName("County boundaries: 400 without state, before the service is called")
    void countyBoundariesMissingState() throws Exception {
        mockMvc.perform(get("/api/locations/counties/boundaries"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(locationService);
    }
}
