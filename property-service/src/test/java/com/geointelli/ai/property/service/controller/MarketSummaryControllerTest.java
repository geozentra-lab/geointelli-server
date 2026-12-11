package com.geointelli.ai.property.service.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.geointelli.ai.property.service.advice.GlobalExceptionHandler;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;
import com.geointelli.ai.property.service.service.MarketSummaryService;

/** SCRUM-136: binding of GET /api/markets/{marketId}/summary and its 400 answers. */
class MarketSummaryControllerTest {
    private final MarketSummaryService service = mock(MarketSummaryService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mvc = MockMvcBuilders.standaloneSetup(new MarketSummaryController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .build();
    }

    @Test
    @DisplayName("The market id, the period and both sources reach the service; the summary is returned as JSON")
    void bindsPathAndQuery() throws Exception {
        MarketSummaryDTO summary = new MarketSummaryDTO();
        summary.setMarketId("COUNTY-12086");
        summary.setStatus(MarketSummaryDTO.STATUS_PARTIAL);
        summary.setRequestedFrom(LocalDate.of(2025, 12, 1));
        when(service.getSummary(any(), any(), any(), any(), any())).thenReturn(summary);

        mvc.perform(get("/api/markets/COUNTY-12086/summary").param("from", "2025-12-01").param("to", "2026-11-30")
                        .param("source", "REALTOR_COM_RESEARCH").param("rentSource", "US_CENSUS_ACS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.marketId").value("COUNTY-12086"))
                .andExpect(jsonPath("$.status").value("PARTIAL"))
                .andExpect(jsonPath("$.requestedFrom").value("2025-12-01"));
        verify(service).getSummary("COUNTY-12086", LocalDate.of(2025, 12, 1), LocalDate.of(2026, 11, 30),
                "REALTOR_COM_RESEARCH", "US_CENSUS_ACS");
    }

    @Test
    @DisplayName("Without a period the service gets nulls and uses the default period")
    void noPeriod() throws Exception {
        when(service.getSummary(any(), any(), any(), any(), any())).thenReturn(new MarketSummaryDTO());

        mvc.perform(get("/api/markets/ZIP-33139/summary")).andExpect(status().isOk());
        verify(service).getSummary("ZIP-33139", null, null, null, null);
    }

    @Test
    @DisplayName("An invalid market or period from the service is a 400 with its message")
    void invalidInputIs400() throws Exception {
        when(service.getSummary(eq("TOWN-1"), any(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("marketId must be the level and the code joined by a hyphen: "
                        + "STATE-FL, COUNTY-12086 or ZIP-33139"));

        mvc.perform(get("/api/markets/TOWN-1/summary"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("marketId must be the level and the code joined by a hyphen: "
                        + "STATE-FL, COUNTY-12086 or ZIP-33139"));
    }

    @Test
    @DisplayName("A date that is not yyyy-MM-dd is a 400 before the service is called")
    void badDateIs400() throws Exception {
        mvc.perform(get("/api/markets/ZIP-33139/summary").param("from", "12/01/2025").param("to", "2026-11-30"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
