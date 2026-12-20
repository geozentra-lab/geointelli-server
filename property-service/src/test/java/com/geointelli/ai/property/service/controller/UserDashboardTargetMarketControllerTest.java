package com.geointelli.ai.property.service.controller;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.advice.GlobalExceptionHandler;
import com.geointelli.ai.property.service.dto.TargetMarketCardDTO;
import com.geointelli.ai.property.service.service.UserDashboardTargetMarketService;

/** SCRUM-100: binding of GET /api/dashboards/user/target-market and its 400 and 404 answers. */
class UserDashboardTargetMarketControllerTest {
    private static final String URL = "/api/dashboards/user/target-market";

    private final UserDashboardTargetMarketService service = mock(UserDashboardTargetMarketService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new UserDashboardTargetMarketController(service))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    @DisplayName("Without countyId the service gets null; an UNAVAILABLE card is a 200")
    void noCountyId() throws Exception {
        TargetMarketCardDTO card = new TargetMarketCardDTO();
        card.setStatus(TargetMarketCardDTO.STATUS_UNAVAILABLE);
        card.setUnavailableReason(TargetMarketCardDTO.REASON_NO_TARGET_MARKET);
        when(service.getTargetMarketCard(null)).thenReturn(card);

        mvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.unavailableReason").value("NO_TARGET_MARKET"))
                .andExpect(jsonPath("$.summary").isEmpty());
        verify(service).getTargetMarketCard(null);
    }

    @Test
    @DisplayName("countyId reaches the service")
    void countyId() throws Exception {
        when(service.getTargetMarketCard(7L)).thenReturn(new TargetMarketCardDTO());

        mvc.perform(get(URL).param("countyId", "7")).andExpect(status().isOk());
        verify(service).getTargetMarketCard(7L);
    }

    @Test
    @DisplayName("A countyId that is not a number is a 400 before the service is called")
    void notANumber() throws Exception {
        mvc.perform(get(URL).param("countyId", "miami")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("A countyId refused by the service is a 400, one that is not mine a 404")
    void refusedCountyId() throws Exception {
        when(service.getTargetMarketCard(0L))
                .thenThrow(new IllegalArgumentException("countyId must be positive, got 0"));
        when(service.getTargetMarketCard(9L))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Target market not found"));

        mvc.perform(get(URL).param("countyId", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("countyId must be positive, got 0"));
        mvc.perform(get(URL).param("countyId", "9"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Target market not found"));
    }
}
