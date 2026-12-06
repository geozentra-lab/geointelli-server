package com.geointelli.ai.property.service.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO;
import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO.AddressSuggestionDTO;
import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO.PlaceSuggestionDTO;
import com.geointelli.ai.property.service.service.SearchSuggestionService;

/** The suggestions endpoint of the unified map search (SCRUM-219): JSON shape and 400 for a missing or short q. */
@WebMvcTest(SearchController.class)
@AutoConfigureMockMvc(addFilters = false)
class SearchControllerTest {

    static SearchSuggestionsDTO suggestions() {
        SearchSuggestionsDTO result = new SearchSuggestionsDTO();
        result.setQuery("mia");
        result.getPlaces().add(new PlaceSuggestionDTO("CITY", "1245000", "Miami", "Miami, FL", "FL",
                List.of("12086"), List.of(-80.32, 25.71, -80.14, 25.86), true));
        result.getPlaces().add(new PlaceSuggestionDTO("NEIGHBORHOOD", "33", "Little Havana",
                "Little Havana, Miami, FL", "FL", List.of("12086"), null, false));
        result.getAddresses().add(new AddressSuggestionDTO(167663L, "1421 BRICKELL AVE, Miami, FL 33131"));
        return result;
    }

    @Autowired
    MockMvc mockMvc;

    @MockBean
    SearchSuggestionService service;

    @Test
    @DisplayName("200 with both groups; a place without an outline has a null box")
    void suggestions200() throws Exception {
        when(service.suggest("mia")).thenReturn(suggestions());

        mockMvc.perform(get("/api/search/suggest").param("q", "mia"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.query").value("mia"))
                .andExpect(jsonPath("$.firstGroup").value("PLACES"))
                .andExpect(jsonPath("$.places[0].type").value("CITY"))
                .andExpect(jsonPath("$.places[0].id").value("1245000"))
                .andExpect(jsonPath("$.places[0].label").value("Miami, FL"))
                .andExpect(jsonPath("$.places[0].state").value("FL"))
                .andExpect(jsonPath("$.places[0].counties[0]").value("12086"))
                .andExpect(jsonPath("$.places[0].bbox[0]").value(-80.32))
                .andExpect(jsonPath("$.places[0].bbox[3]").value(25.86))
                .andExpect(jsonPath("$.places[0].hasData").value(true))
                .andExpect(jsonPath("$.places[1].bbox").value(nullValue()))
                .andExpect(jsonPath("$.places[1].hasData").value(false))
                .andExpect(jsonPath("$.addresses[0].propertyId").value(167663))
                .andExpect(jsonPath("$.addresses[0].label").value("1421 BRICKELL AVE, Miami, FL 33131"));
    }

    @Test
    @DisplayName("400 without q, before the service is called")
    void missingQuery() throws Exception {
        mockMvc.perform(get("/api/search/suggest"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("q is required"));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("400 with the service's message for a too short q")
    void shortQuery() throws Exception {
        when(service.suggest("m")).thenThrow(new IllegalArgumentException("q must have at least 2 characters"));

        mockMvc.perform(get("/api/search/suggest").param("q", "m"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("q must have at least 2 characters"));
    }
}
