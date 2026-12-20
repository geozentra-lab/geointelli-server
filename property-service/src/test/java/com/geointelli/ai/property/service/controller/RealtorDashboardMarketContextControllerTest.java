package com.geointelli.ai.property.service.controller;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.advice.GlobalExceptionHandler;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO;
import com.geointelli.ai.property.service.service.RealtorDashboardMarketContextService;

/** SCRUM-111: binding of GET /api/dashboards/realtor/market-context and its 400 and 404 answers. */
class RealtorDashboardMarketContextControllerTest {
    private static final String URL = "/api/dashboards/realtor/market-context";

    private final RealtorDashboardMarketContextService service = mock(RealtorDashboardMarketContextService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new RealtorDashboardMarketContextController(service))
        .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    @DisplayName("Without parameters: no propertyId and limit 3; an UNAVAILABLE card is a 200")
    void defaults() throws Exception {
        RealtorMarketContextCardDTO card = new RealtorMarketContextCardDTO();
        card.setStatus(RealtorMarketContextCardDTO.STATUS_UNAVAILABLE);
        card.setUnavailableReason(RealtorMarketContextCardDTO.REASON_NO_ACTIVE_PROPERTY);
        card.setProperties(List.of());
        when(service.getMarketContextCard(null, 3)).thenReturn(card);

        mvc.perform(get(URL))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UNAVAILABLE"))
            .andExpect(jsonPath("$.unavailableReason").value("NO_ACTIVE_PROPERTY"))
            .andExpect(jsonPath("$.properties").isEmpty());
    }

    @Test
    @DisplayName("propertyId and limit reach the service")
    void parameters() throws Exception {
        when(service.getMarketContextCard(1201L, 5)).thenReturn(new RealtorMarketContextCardDTO());

        mvc.perform(get(URL).param("propertyId", "1201").param("limit", "5")).andExpect(status().isOk());
        verify(service).getMarketContextCard(1201L, 5);
    }

    @ParameterizedTest
    @CsvSource({ "propertyId,abc", "limit,abc" })
    @DisplayName("A parameter that is not a number is a 400 before the service is called")
    void notANumber(String name, String value) throws Exception {
        mvc.perform(get(URL).param(name, value)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("A value refused by the service is a 400, a property that is not in my records a 404")
    void refused() throws Exception {
        when(service.getMarketContextCard(null, 6))
            .thenThrow(new IllegalArgumentException("limit must be between 1 and 5, got 6"));
        when(service.getMarketContextCard(9L, 3)).thenThrow(
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Property not found in your open deals and leads"));

        mvc.perform(get(URL).param("limit", "6"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("limit must be between 1 and 5, got 6"));
        mvc.perform(get(URL).param("propertyId", "9"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.message").value("Property not found in your open deals and leads"));
    }
}
