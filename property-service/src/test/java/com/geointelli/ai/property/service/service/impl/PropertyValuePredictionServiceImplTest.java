package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mapstruct.factory.Mappers;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.PropertyValuePredictionDTO;
import com.geointelli.ai.property.service.dto.ValuationResponse;
import com.geointelli.ai.property.service.dto.ValuationResponse.Reason;
import com.geointelli.ai.property.service.entity.PropertyValuePrediction;
import com.geointelli.ai.property.service.exception.PropertyValuePredictionNotFoundException;
import com.geointelli.ai.property.service.mapper.PropertyValuePredictionMapper;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.repository.PropertyValuePredictionRepository;
import com.geointelli.ai.property.service.service.ComparableService;

/** Runs the real valuation status rule and the real mapper against an isolated repository. */
class PropertyValuePredictionServiceImplTest {
    /** The fields the valuation endpoint still shows for an unsupported valuation. */
    private static final List<String> SHOWN_WHEN_UNSUPPORTED = List.of("propertyId", "valuationStatus",
        "statusReasons", "valuationMethod", "modelVersion", "predictionDate", "dataThrough");

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private PropertyValuePredictionRepository repository;
    private ValuationServiceImpl valuation;
    private PropertyValuePredictionServiceImpl service;

    @BeforeEach
    void setUp() {
        repository = mock(PropertyValuePredictionRepository.class);
        PropertyRepository properties = mock(PropertyRepository.class);
        when(properties.existsById(anyLong())).thenReturn(true);
        valuation = new ValuationServiceImpl(properties, repository, mock(ComparableService.class), new ObjectMapper());
        service = new PropertyValuePredictionServiceImpl(repository,
            Mappers.getMapper(PropertyValuePredictionMapper.class), valuation, new ObjectMapper());
    }

    private static PropertyValuePrediction prediction(long propertyId, String status, String predicted, String forecast1y) {
        PropertyValuePrediction p = new PropertyValuePrediction();
        p.setPropertyId(propertyId);
        p.setValuationStatus(status);
        p.setPredictedPrice(predicted == null ? null : new BigDecimal(predicted));
        p.setForecast1y(forecast1y == null ? null : new BigDecimal(forecast1y));
        p.setLastSalePrice(new BigDecimal("100000"));
        return p;
    }

    /** A stored prediction with every field set, under the given status and reasons. */
    private static PropertyValuePrediction stored(long propertyId, String status, String reasons) {
        PropertyValuePrediction p = new PropertyValuePrediction();
        p.setPropertyId(propertyId);
        p.setValuationStatus(status);
        p.setStatusReasons(reasons);
        p.setPredictedPrice(new BigDecimal("734031.06"));
        p.setPredictedPriceLow(new BigDecimal("438846.44"));
        p.setPredictedPriceHigh(new BigDecimal("1227766.50"));
        p.setPredictedPriceLow90(new BigDecimal("400000.00"));
        p.setPredictedPriceHigh90(new BigDecimal("1300000.00"));
        p.setConfidence("medium");
        p.setConfidenceScore(74);
        p.setHasSaleHistory(true);
        p.setLastSalePrice(new BigDecimal("751000.00"));
        p.setLastSaleDate(LocalDate.of(2023, 8, 15));
        p.setForecast1y(new BigDecimal("717445.00"));
        p.setForecast1yLow(new BigDecimal("600000.00"));
        p.setForecast1yHigh(new BigDecimal("850000.00"));
        p.setUnchangedHomeValue1y(new BigDecimal("720000.00"));
        p.setForecast3y(new BigDecimal("760000.00"));
        p.setForecast3yLow(new BigDecimal("500000.00"));
        p.setForecast3yHigh(new BigDecimal("1000000.00"));
        p.setForecast5y(new BigDecimal("800000.00"));
        p.setForecast5yLow(new BigDecimal("450000.00"));
        p.setForecast5yHigh(new BigDecimal("1200000.00"));
        p.setForecast7y(new BigDecimal("850000.00"));
        p.setForecast7yLow(new BigDecimal("420000.00"));
        p.setForecast7yHigh(new BigDecimal("1400000.00"));
        p.setMarketOutlook1yPct(-2.1);
        p.setPredictionDate(LocalDate.of(2026, 6, 25));
        p.setDataThrough(LocalDate.of(2026, 6, 20));
        p.setModelVersion("v13");
        p.setNotes("[\"Stored model note.\"]");
        p.setValuationMethod("gbm_hedonic");
        p.setValuationFactors("{\"baseline\":700000,\"factors\":[]}");
        p.setRunId("run-20260625");
        p.setInputHash("abcdef0123456789");
        return p;
    }

    /** Names of the fields that are set in the JSON the endpoints return. */
    private List<String> setFields(PropertyValuePredictionDTO dto) {
        Map<String, Object> fields = json.convertValue(dto, new TypeReference<Map<String, Object>>() {});
        return fields.entrySet().stream().filter(e -> e.getValue() != null).map(Map.Entry::getKey)
            .collect(Collectors.toList());
    }

    @ParameterizedTest
    @CsvSource({
        "supported, 800000, 840000, 5.0000",
        "limited, 800000, 760000, -5.0000",
        "supported, 800000, 800000, 0.0000",
        "supported, 300000, 310000, 3.3333"
    })
    @DisplayName("When the valuation is supported or limited, then growth is the projected 1-year change from the predicted price")
    void whenSupported_thenOneYearChange(String status, String predicted, String forecast, String expected) throws Exception {
        when(repository.findByPropertyId(1L)).thenReturn(Optional.of(prediction(1L, status, predicted, forecast)));

        assertThat(service.getPropertyValuePredictionById(1L).getGrowthPercentage()).isEqualTo(new BigDecimal(expected));
    }

    @Test
    @DisplayName("When there is a last sale price, then growth does not use it")
    void whenLastSale_thenNotUsed() throws Exception {
        PropertyValuePrediction p = prediction(1L, "supported", "800000", "840000");
        p.setLastSalePrice(new BigDecimal("400000"));
        when(repository.findByPropertyId(1L)).thenReturn(Optional.of(p));

        assertThat(service.getPropertyValuePredictionById(1L).getGrowthPercentage()).isEqualTo(new BigDecimal("5.0000"));
    }

    @ParameterizedTest
    @CsvSource(value = {
        "unsupported, 800000, 840000",
        "NULL, 800000, 840000",
        "experimental, 800000, 840000",
        "supported, NULL, 840000",
        "supported, 0, 840000",
        "supported, -1, 840000",
        "supported, 800000, NULL",
        "supported, 800000, 0"
    }, nullValues = "NULL")
    @DisplayName("When the valuation is unsupported or an input is missing or not positive, then growth is null, not zero")
    void whenUnavailable_thenNull(String status, String predicted, String forecast) throws Exception {
        when(repository.findByPropertyId(1L)).thenReturn(Optional.of(prediction(1L, status, predicted, forecast)));

        assertThat(service.getPropertyValuePredictionById(1L).getGrowthPercentage()).isNull();
    }

    @Test
    @DisplayName("When the property has no prediction, then PropertyValuePredictionNotFoundException is thrown")
    void whenMissing_thenNotFound() {
        when(repository.findByPropertyId(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getPropertyValuePredictionById(1L))
            .isInstanceOf(PropertyValuePredictionNotFoundException.class);
    }

    @Test
    @DisplayName("When several IDs are requested, then duplicates are removed and each growth is computed on its own")
    void whenSeveralIds_thenEachComputed() throws Exception {
        when(repository.findByPropertyIdIn(List.of(1L, 2L))).thenReturn(List.of(
            prediction(1L, "supported", "800000", "840000"),
            prediction(2L, "unsupported", "500000", "520000")));

        List<PropertyValuePredictionDTO> result = service.getPropertyValuePredictionByIds(List.of(1L, 2L, 1L));

        verify(repository).findByPropertyIdIn(List.of(1L, 2L));
        assertThat(result).extracting(PropertyValuePredictionDTO::getPropertyId).containsExactly(1L, 2L);
        assertThat(result.get(0).getGrowthPercentage()).isEqualTo(new BigDecimal("5.0000"));
        assertThat(result.get(1).getGrowthPercentage()).isNull();
    }

    @Test
    @DisplayName("When none of the IDs has a prediction, then PropertyValuePredictionNotFoundException is thrown")
    void whenNoneFound_thenNotFound() {
        when(repository.findByPropertyIdIn(List.of(9L))).thenReturn(List.of());

        assertThatThrownBy(() -> service.getPropertyValuePredictionByIds(List.of(9L)))
            .isInstanceOf(PropertyValuePredictionNotFoundException.class);
    }

    @Nested
    @DisplayName("Status of the valuation endpoint")
    class ValuationStatus {
        @Test
        @DisplayName("When the stored status is null, then the prediction is unsupported with no_estimate and only the "
            + "method fields are kept")
        void whenStatusNull_thenUnsupportedAndValuesWithheld() throws Exception {
            when(repository.findByPropertyId(2L)).thenReturn(Optional.of(stored(2L, null, null)));

            PropertyValuePredictionDTO dto = service.getPropertyValuePredictionById(2L);

            assertThat(dto.getValuationStatus()).isEqualTo("unsupported");
            assertThat(dto.getStatusReasons()).isEqualTo("[\"no_estimate\"]");
            assertThat(dto.getPredictedPrice()).isNull();
            assertThat(dto.getGrowthPercentage()).isNull();
            assertThat(dto.getModelVersion()).isEqualTo("v13");
            assertThat(dto.getPredictionDate()).isEqualTo(LocalDate.of(2026, 6, 25));
            assertThat(setFields(dto)).containsExactlyInAnyOrderElementsOf(SHOWN_WHEN_UNSUPPORTED);
        }

        @Test
        @DisplayName("When the stored status is unsupported, then its stored value is withheld and its reasons kept")
        void whenStoredUnsupported_thenValueWithheld() throws Exception {
            when(repository.findByPropertyId(2L))
                .thenReturn(Optional.of(stored(2L, "unsupported", "[\"no_living_area\", \"low_confidence\"]")));

            PropertyValuePredictionDTO dto = service.getPropertyValuePredictionById(2L);

            assertThat(dto.getValuationStatus()).isEqualTo("unsupported");
            assertThat(dto.getStatusReasons()).isEqualTo("[\"no_living_area\",\"low_confidence\"]");
            assertThat(setFields(dto)).containsExactlyInAnyOrderElementsOf(SHOWN_WHEN_UNSUPPORTED);
        }

        @Test
        @DisplayName("When the stored status is unknown, then it is unsupported and the raw status is a reason code")
        void whenStatusUnknown_thenUnsupported() throws Exception {
            when(repository.findByPropertyId(2L)).thenReturn(Optional.of(stored(2L, "experimental", "[]")));

            PropertyValuePredictionDTO dto = service.getPropertyValuePredictionById(2L);

            assertThat(dto.getValuationStatus()).isEqualTo("unsupported");
            assertThat(dto.getStatusReasons()).isEqualTo("[\"experimental\",\"no_estimate\"]");
            assertThat(dto.getPredictedPrice()).isNull();
        }

        @Test
        @DisplayName("When a supported prediction has no predicted price, then it is unsupported with no_estimate")
        void whenSupportedWithoutPrice_thenUnsupported() throws Exception {
            PropertyValuePrediction p = stored(2L, "supported", "[\"no_sale_history\"]");
            p.setPredictedPrice(null);
            when(repository.findByPropertyId(2L)).thenReturn(Optional.of(p));

            PropertyValuePredictionDTO dto = service.getPropertyValuePredictionById(2L);

            assertThat(dto.getValuationStatus()).isEqualTo("unsupported");
            assertThat(dto.getStatusReasons()).isEqualTo("[\"no_sale_history\",\"no_estimate\"]");
            assertThat(dto.getPredictedPriceLow()).isNull();
            assertThat(dto.getForecast1y()).isNull();
        }

        @Test
        @DisplayName("When the valuation is supported, then every stored field is returned unchanged")
        void whenSupported_thenStoredFieldsUnchanged() throws Exception {
            when(repository.findByPropertyId(2L)).thenReturn(Optional.of(stored(2L, "supported", "[]")));

            PropertyValuePredictionDTO dto = service.getPropertyValuePredictionById(2L);

            assertThat(dto.getValuationStatus()).isEqualTo("supported");
            assertThat(dto.getStatusReasons()).isEqualTo("[]");
            assertThat(dto.getPredictedPrice()).isEqualTo(new BigDecimal("734031.06"));
            assertThat(dto.getPredictedPriceHigh90()).isEqualTo(new BigDecimal("1300000.00"));
            assertThat(dto.getConfidenceScore()).isEqualTo(74);
            assertThat(dto.getForecast5yHigh()).isEqualTo(new BigDecimal("1200000.00"));
            assertThat(dto.getLastSaleDate()).isEqualTo(LocalDate.of(2023, 8, 15));
            assertThat(dto.getRunId()).isEqualTo("run-20260625");
            assertThat(dto.getGrowthPercentage()).isEqualTo(new BigDecimal("-2.2596"));
            assertThat(json.convertValue(dto, new TypeReference<Map<String, Object>>() {})).doesNotContainValue(null);
        }

        @Test
        @DisplayName("When the valuation is limited, then the value is returned with the stored reason codes")
        void whenLimited_thenValueAndReasons() throws Exception {
            when(repository.findByPropertyId(2L))
                .thenReturn(Optional.of(stored(2L, "limited", "[\"high_value_segment\",\"future_code\"]")));

            PropertyValuePredictionDTO dto = service.getPropertyValuePredictionById(2L);

            assertThat(dto.getValuationStatus()).isEqualTo("limited");
            assertThat(dto.getStatusReasons()).isEqualTo("[\"high_value_segment\",\"future_code\"]");
            assertThat(dto.getPredictedPrice()).isEqualTo(new BigDecimal("734031.06"));
        }

        @Test
        @DisplayName("When several IDs are requested, then each prediction gets its own status and only unsupported "
            + "values are withheld")
        void whenBulk_thenEachDecided() throws Exception {
            when(repository.findByPropertyIdIn(List.of(2L, 3L))).thenReturn(List.of(
                stored(2L, null, null), stored(3L, "supported", "[]")));

            List<PropertyValuePredictionDTO> result = service.getPropertyValuePredictionByIds(List.of(2L, 3L));

            assertThat(result).extracting(PropertyValuePredictionDTO::getValuationStatus)
                .containsExactly("unsupported", "supported");
            assertThat(result.get(0).getPredictedPrice()).isNull();
            assertThat(result.get(1).getPredictedPrice()).isEqualTo(new BigDecimal("734031.06"));
        }

        @ParameterizedTest
        @CsvSource(value = {
            "NULL, NULL",
            "'', []",
            "experimental, []",
            "unsupported, '[\"no_living_area\"]'",
            "unsupported, []",
            "supported, not json",
            "supported, '[\"low_confidence\", 7]'",
            "limited, '[\"high_value_segment\"]'"
        }, nullValues = "NULL")
        @DisplayName("For any stored status and reasons, then status, reasons and value match the valuation endpoint")
        void whenAnyStoredStatus_thenSameAsValuationEndpoint(String status, String reasons) throws Exception {
            PropertyValuePrediction p = stored(2L, status, reasons);
            when(repository.findByPropertyId(2L)).thenReturn(Optional.of(p));

            PropertyValuePredictionDTO dto = service.getPropertyValuePredictionById(2L);
            ValuationResponse shown = valuation.getValuationWithoutComparables(2L);

            assertThat(dto.getValuationStatus()).isEqualTo(shown.status());
            assertThat(json.readValue(dto.getStatusReasons(), String[].class))
                .containsExactlyElementsOf(shown.reasons().stream().map(Reason::code).toList());
            assertThat(dto.getPredictedPrice()).isEqualTo(shown.estimate() == null ? null : shown.estimate().value());
        }
    }
}
