package com.geointelli.ai.property.service.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.advice.GlobalExceptionHandler;
import com.geointelli.ai.property.service.dto.RealtorServiceZipDTO;
import com.geointelli.ai.property.service.dto.RealtorServiceZipsDTO;
import com.geointelli.ai.property.service.dto.RealtorServiceZipsRequest;
import com.geointelli.ai.property.service.dto.ServiceZipSuggestionDTO;
import com.geointelli.ai.property.service.dto.ServiceZipSuggestionsDTO;
import com.geointelli.ai.property.service.dto.SkippedServiceZipDTO;
import com.geointelli.ai.property.service.enums.ServiceZipSuggestionSource;
import com.geointelli.ai.property.service.service.RealtorServiceZipService;

/**
 * Binding of GET and PUT /api/realtors/me/service-zips, their 400 and 409 answers, and GET
 * /api/realtors/me/service-zips/suggestions.
 */
class RealtorServiceZipControllerTest {
    private static final String URL = "/api/realtors/me/service-zips";

    private final RealtorServiceZipService service = mock(RealtorServiceZipService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new RealtorServiceZipController(service))
        .setControllerAdvice(new GlobalExceptionHandler()).build();

    private static RealtorServiceZipsDTO answer() {
        return new RealtorServiceZipsDTO(List.of(new RealtorServiceZipDTO("33101", "FL", List.of("Miami-Dade"), true,
                Instant.parse("2026-12-01T10:00:00Z"))), 1, 50,
                List.of(new SkippedServiceZipDTO("31631", "GA", 1, "Hamilton")));
    }

    @Test
    void getAnswersTheList() throws Exception {
        when(service.getMine()).thenReturn(answer());
        mvc.perform(get(URL)).andExpect(status().isOk())
            .andExpect(jsonPath("$.zips[0].zip").value("33101"))
            .andExpect(jsonPath("$.zips[0].stateCode").value("FL"))
            .andExpect(jsonPath("$.zips[0].counties[0]").value("Miami-Dade"))
            .andExpect(jsonPath("$.zips[0].active").value(true))
            .andExpect(jsonPath("$.count").value(1))
            .andExpect(jsonPath("$.maxZips").value(50));
    }

    @Test
    void putPassesTheBodyAndAnswersWithTheSkippedZips() throws Exception {
        when(service.replaceMine(any())).thenReturn(answer());
        mvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON)
                .content("{\"zips\":[\"33101\"],\"counties\":[1]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.skipped[0].zip").value("31631"))
            .andExpect(jsonPath("$.skipped[0].countyName").value("Hamilton"));
        verify(service).replaceMine(new RealtorServiceZipsRequest(List.of("33101"), List.of(1L)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "{\"zips\":[\"3310\"]}", "{\"zips\":[\"3310A\"]}", "{\"zips\":[null]}",
        "{\"counties\":[0]}", "{\"counties\":[null]}", "{\"counties\":[\"x\"]}", "{\"zips\":\"33101\"}", "not json" })
    void aBadBodyIs400BeforeTheService(String body) throws Exception {
        mvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400));
        verifyNoInteractions(service);
    }

    @Test
    void serviceErrorsBecome400And409() throws Exception {
        when(service.replaceMine(any())).thenThrow(new IllegalArgumentException("Invalid service area: 00000: x"));
        mvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{\"zips\":[\"00000\"]}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value(containsString("00000")));
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "no license")).when(service).replaceMine(any());
        mvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{\"zips\":[\"33101\"]}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("no license"));
    }

    @Test
    void suggestionsAnswerTheList() throws Exception {
        when(service.suggestMine()).thenReturn(new ServiceZipSuggestionsDTO(List.of(new ServiceZipSuggestionDTO(
                "33131", "FL", List.of("Miami-Dade"), ServiceZipSuggestionSource.DEAL, 42,
                "Deal: Brickell condo sale")), 1, 50));
        mvc.perform(get(URL + "/suggestions")).andExpect(status().isOk())
            .andExpect(jsonPath("$.suggestions[0].zip").value("33131"))
            .andExpect(jsonPath("$.suggestions[0].stateCode").value("FL"))
            .andExpect(jsonPath("$.suggestions[0].counties[0]").value("Miami-Dade"))
            .andExpect(jsonPath("$.suggestions[0].source").value("DEAL"))
            .andExpect(jsonPath("$.suggestions[0].sourceId").value(42))
            .andExpect(jsonPath("$.suggestions[0].reason").value("Deal: Brickell condo sale"))
            .andExpect(jsonPath("$.count").value(1))
            .andExpect(jsonPath("$.limit").value(50));
    }
}
