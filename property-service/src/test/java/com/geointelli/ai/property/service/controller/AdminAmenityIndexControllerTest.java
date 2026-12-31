package com.geointelli.ai.property.service.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import com.geointelli.ai.property.service.enums.Amenity;
import com.geointelli.ai.property.service.service.AmenityIndexService;
import com.geointelli.ai.property.service.service.AmenityIndexService.Outcome;
import com.geointelli.ai.property.service.service.AmenityIndexService.StartResult;
import com.geointelli.ai.property.service.service.AmenityIndexService.Status;

/** The admin endpoints of the amenity index: start a rebuild (202 or 409) and read its status. */
@WebMvcTest(AdminAmenityIndexController.class)
@AutoConfigureMockMvc(addFilters = false)
class AdminAmenityIndexControllerTest {

    private static final Instant STARTED = Instant.parse("2026-12-31T09:00:00Z");

    @Autowired MockMvc mockMvc;
    @MockBean AmenityIndexService service;

    @Test
    @DisplayName("POST refresh starts the rebuild and answers 202 with running=true")
    void refreshStarts() throws Exception {
        when(service.startRefresh()).thenReturn(StartResult.STARTED);
        when(service.status()).thenReturn(new Status(true, STARTED, null, null, Map.of(), null));

        mockMvc.perform(post("/api/admin/amenity-index/refresh"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.running").value(true))
            .andExpect(jsonPath("$.lastStartedAt").value("2026-12-31T09:00:00Z"))
            .andExpect(jsonPath("$.lastOutcome").doesNotExist());
    }

    @Test
    @DisplayName("POST refresh answers 409 while a rebuild runs, or without the tables of V78")
    void refreshRefused() throws Exception {
        when(service.startRefresh()).thenReturn(StartResult.ALREADY_RUNNING);
        mockMvc.perform(post("/api/admin/amenity-index/refresh"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.message").value(AdminAmenityIndexController.ALREADY_RUNNING));

        when(service.startRefresh()).thenReturn(StartResult.TABLES_MISSING);
        mockMvc.perform(post("/api/admin/amenity-index/refresh"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.message").value(AdminAmenityIndexController.TABLES_MISSING));
    }

    @Test
    @DisplayName("GET status shows the last rebuild: outcome, times, properties per amenity, error")
    void statusShowsTheLastRebuild() throws Exception {
        when(service.status()).thenReturn(new Status(false, STARTED, STARTED.plusSeconds(312), Outcome.SUCCESS,
            Map.of(Amenity.POOL, 1_829_640, Amenity.DOCK, 228_393), null));

        mockMvc.perform(get("/api/admin/amenity-index/status"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.running").value(false))
            .andExpect(jsonPath("$.lastFinishedAt").value("2026-12-31T09:05:12Z"))
            .andExpect(jsonPath("$.lastOutcome").value("SUCCESS"))
            .andExpect(jsonPath("$.properties.POOL").value(1_829_640))
            .andExpect(jsonPath("$.properties.DOCK").value(228_393))
            .andExpect(jsonPath("$.lastError").doesNotExist());
    }
}
