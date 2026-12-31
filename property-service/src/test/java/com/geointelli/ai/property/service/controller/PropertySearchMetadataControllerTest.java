package com.geointelli.ai.property.service.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.geointelli.ai.property.service.advice.GlobalExceptionHandler;
import com.geointelli.ai.property.service.service.ExtraFeatureService;
import com.geointelli.ai.property.service.service.PropertySearchService;
import com.geointelli.ai.property.service.service.PropertyService;
import com.geointelli.ai.property.service.service.ValuationService;
import com.geointelli.ai.property.service.service.impl.PropertySearchMetadataServiceImpl;

/** SCRUM-262: GET /api/properties/search/metadata answers the catalogue as JSON. */
class PropertySearchMetadataControllerTest {
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new PropertyController(mock(PropertyService.class),
                mock(PropertySearchService.class), mock(ExtraFeatureService.class), mock(ValuationService.class),
                new PropertySearchMetadataServiceImpl()))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void answersTheCatalogue() throws Exception {
        mvc.perform(get("/api/properties/search/metadata"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.filters[0].name").value("state"))
            .andExpect(jsonPath("$.filters[0].group").value("PLACE"))
            .andExpect(jsonPath("$.filters[?(@.name == 'minBedrooms')].min").value(hasItem(0)))
            .andExpect(jsonPath("$.filters[?(@.name == 'minBedrooms')].type").value(hasItem("DECIMAL")))
            .andExpect(jsonPath("$.filters[?(@.name == 'listingStatus')].type").value(hasItem("ENUM_LIST")))
            .andExpect(jsonPath("$.filters[?(@.name == 'minPrice')].unit").value(hasItem("USD")))
            .andExpect(jsonPath("$.filters[*].example").value(everyItem(notNullValue())))
            .andExpect(jsonPath("$.ranges[0].minParam").value("minBedrooms"))
            .andExpect(jsonPath("$.ranges[0].maxParam").value("maxBedrooms"))
            .andExpect(jsonPath("$.ranges[*].inclusive").value(everyItem(is(true))))
            .andExpect(jsonPath("$.sort.sortByParam").value("sortBy"))
            .andExpect(jsonPath("$.sort.fields[0].value").value("id"))
            .andExpect(jsonPath("$.sort.directions[1]").value("desc"))
            .andExpect(jsonPath("$.sort.defaultSortBy").value("id"))
            .andExpect(jsonPath("$.paging.defaultSize").value(20))
            .andExpect(jsonPath("$.paging.maxSize").value(100))
            .andExpect(jsonPath("$.notes").isArray());
    }

    @Test
    void sameAnswerTwice() throws Exception {
        String first = mvc.perform(get("/api/properties/search/metadata"))
            .andReturn().getResponse().getContentAsString();
        String second = mvc.perform(get("/api/properties/search/metadata"))
            .andReturn().getResponse().getContentAsString();
        assertThat(second).isEqualTo(first);
    }
}
