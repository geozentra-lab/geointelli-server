package com.geointelli.ai.property.service.controller;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.service.PropertySearchMetadataService;
import com.geointelli.ai.property.service.advice.GlobalExceptionHandler;
import com.geointelli.ai.property.service.dto.ComparableResponse;
import com.geointelli.ai.property.service.entity.PropertyValuePrediction;
import com.geointelli.ai.property.service.mapper.PropertyValuePredictionMapper;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.repository.PropertyValuePredictionRepository;
import com.geointelli.ai.property.service.service.ComparableService;
import com.geointelli.ai.property.service.service.ExtraFeatureService;
import com.geointelli.ai.property.service.service.PropertySearchService;
import com.geointelli.ai.property.service.service.PropertyService;
import com.geointelli.ai.property.service.service.impl.PropertyValuePredictionServiceImpl;
import com.geointelli.ai.property.service.service.impl.ValuationServiceImpl;

/**
 * The stored-prediction endpoints and the valuation endpoint over the real services and one isolated repository:
 * for the same stored row both must report the same status, and the value only where the valuation shows it.
 */
class PropertyValuePredictionControllerTest {
    private final PropertyRepository properties = mock(PropertyRepository.class);
    private final PropertyValuePredictionRepository predictions = mock(PropertyValuePredictionRepository.class);
    private final ComparableService comparables = mock(ComparableService.class);
    private PropertyValuePrediction prediction;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        when(properties.existsById(2L)).thenReturn(true);
        // As an older model version stored it: a value and its range, but no status, reasons or forecast ranges
        prediction = new PropertyValuePrediction();
        prediction.setPropertyId(2L);
        prediction.setPredictedPrice(new BigDecimal("734031.06"));
        prediction.setPredictedPriceLow(new BigDecimal("438846.44"));
        prediction.setPredictedPriceHigh(new BigDecimal("1227766.50"));
        prediction.setConfidenceScore(74);
        prediction.setForecast1y(new BigDecimal("717445.00"));
        prediction.setLastSalePrice(new BigDecimal("751000.00"));
        prediction.setPredictionDate(LocalDate.of(2026, 6, 25));
        prediction.setModelVersion("v13");
        when(predictions.findByPropertyId(2L)).thenReturn(Optional.of(prediction));
        when(predictions.findByPropertyIdIn(List.of(2L))).thenReturn(List.of(prediction));
        ComparableResponse found = new ComparableResponse();
        found.setStatus("COMPARABLES_FOUND");
        when(comparables.findComparables(eq(2L), any())).thenReturn(found);

        var valuation = new ValuationServiceImpl(properties, predictions, comparables, new ObjectMapper());
        var stored = new PropertyValuePredictionServiceImpl(predictions,
            Mappers.getMapper(PropertyValuePredictionMapper.class), valuation, new ObjectMapper());
        mvc = MockMvcBuilders.standaloneSetup(new PropertyValuePredictionController(stored),
                new PropertyController(mock(PropertyService.class), mock(PropertySearchService.class),
                    mock(ExtraFeatureService.class), valuation, mock(PropertySearchMetadataService.class)))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    @DisplayName("When the stored status is null, then both endpoints say unsupported/no_estimate and neither shows "
        + "the value")
    void whenStatusNull_thenBothUnsupportedWithoutValue() throws Exception {
        mvc.perform(get("/api/properties/id/2/valuation"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("unsupported"))
            .andExpect(jsonPath("$.reasons[*].code").value(contains("no_estimate")))
            .andExpect(jsonPath("$.estimate").doesNotExist())
            .andExpect(jsonPath("$.forecasts").doesNotExist())
            .andExpect(jsonPath("$.method.modelVersion").value("v13"));

        mvc.perform(get("/api/predictions/bypropertyid").param("propertyId", "2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.propertyId").value(2))
            .andExpect(jsonPath("$.valuationStatus").value("unsupported"))
            .andExpect(jsonPath("$.statusReasons").value("[\"no_estimate\"]"))
            .andExpect(jsonPath("$.predictedPrice").value(nullValue()))
            .andExpect(jsonPath("$.predictedPriceLow").value(nullValue()))
            .andExpect(jsonPath("$.predictedPriceHigh").value(nullValue()))
            .andExpect(jsonPath("$.confidenceScore").value(nullValue()))
            .andExpect(jsonPath("$.growthPercentage").value(nullValue()))
            .andExpect(jsonPath("$.forecast1y").value(nullValue()))
            .andExpect(jsonPath("$.lastSalePrice").value(nullValue()))
            .andExpect(jsonPath("$.modelVersion").value("v13"))
            .andExpect(jsonPath("$.predictionDate").isNotEmpty());
    }

    @Test
    @DisplayName("When the stored status is null, then the bulk endpoint also says unsupported without the value")
    void whenStatusNull_thenBulkUnsupportedWithoutValue() throws Exception {
        mvc.perform(post("/api/predictions/bulk").contentType(MediaType.APPLICATION_JSON)
                .content("{\"propertyIds\":[2]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$['2'].valuationStatus").value("unsupported"))
            .andExpect(jsonPath("$['2'].statusReasons").value("[\"no_estimate\"]"))
            .andExpect(jsonPath("$['2'].predictedPrice").value(nullValue()))
            .andExpect(jsonPath("$['2'].growthPercentage").value(nullValue()));
    }

    @Test
    @DisplayName("When the valuation is supported, then both endpoints say supported with the same value")
    void whenSupported_thenBothSupportedWithSameValue() throws Exception {
        prediction.setValuationStatus("supported");
        prediction.setStatusReasons("[]");

        mvc.perform(get("/api/properties/id/2/valuation"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("supported"))
            .andExpect(jsonPath("$.reasons").isEmpty())
            .andExpect(jsonPath("$.estimate.value").value(734031.06));

        mvc.perform(get("/api/predictions/bypropertyid").param("propertyId", "2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.valuationStatus").value("supported"))
            .andExpect(jsonPath("$.statusReasons").value("[]"))
            .andExpect(jsonPath("$.predictedPrice").value(734031.06))
            .andExpect(jsonPath("$.predictedPriceLow").value(438846.44))
            .andExpect(jsonPath("$.growthPercentage").value(-2.2596))
            .andExpect(jsonPath("$.lastSalePrice").value(751000.00));
    }

    @Test
    @DisplayName("When the valuation is limited, then both endpoints say limited with the same reasons and value")
    void whenLimited_thenBothLimitedWithSameReasonsAndValue() throws Exception {
        prediction.setValuationStatus("limited");
        prediction.setStatusReasons("[\"high_value_segment\",\"low_confidence\"]");

        mvc.perform(get("/api/properties/id/2/valuation"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("limited"))
            .andExpect(jsonPath("$.reasons[*].code").value(contains("high_value_segment", "low_confidence")))
            .andExpect(jsonPath("$.estimate.value").value(734031.06));

        mvc.perform(get("/api/predictions/bypropertyid").param("propertyId", "2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.valuationStatus").value("limited"))
            .andExpect(jsonPath("$.statusReasons").value("[\"high_value_segment\",\"low_confidence\"]"))
            .andExpect(jsonPath("$.predictedPrice").value(734031.06));
    }

    @Test
    @DisplayName("When the stored status is unsupported, then neither endpoint shows the stored value")
    void whenStoredUnsupported_thenNeitherShowsValue() throws Exception {
        prediction.setValuationStatus("unsupported");
        prediction.setStatusReasons("[\"no_living_area\"]");

        mvc.perform(get("/api/properties/id/2/valuation"))
            .andExpect(jsonPath("$.status").value("unsupported"))
            .andExpect(jsonPath("$.reasons[*].code").value(contains("no_living_area")))
            .andExpect(jsonPath("$.estimate").doesNotExist());

        mvc.perform(get("/api/predictions/bypropertyid").param("propertyId", "2"))
            .andExpect(jsonPath("$.valuationStatus").value("unsupported"))
            .andExpect(jsonPath("$.statusReasons").value("[\"no_living_area\"]"))
            .andExpect(jsonPath("$.predictedPrice").value(nullValue()));
    }
}
