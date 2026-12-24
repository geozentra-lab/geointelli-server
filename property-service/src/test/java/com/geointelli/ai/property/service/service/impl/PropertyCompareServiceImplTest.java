package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.PropertyCompareRequest;
import com.geointelli.ai.property.service.dto.PropertyComparisonDTO;
import com.geointelli.ai.property.service.dto.PropertyDTO;
import com.geointelli.ai.property.service.entity.PropertyValuePrediction;
import com.geointelli.ai.property.service.mapper.PropertyValuePredictionMapper;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.repository.PropertyValuePredictionRepository;
import com.geointelli.ai.property.service.service.ComparableService;
import com.geointelli.ai.property.service.service.PropertyService;
import com.geointelli.ai.property.service.service.SchoolAnalysisService;
import com.geointelli.ai.property.service.service.TransportationAnalysisService;

/** The valuation column over the real stored-prediction and valuation services. */
class PropertyCompareServiceImplTest {
    private final PropertyService propertyService = mock(PropertyService.class);
    private final PropertyValuePredictionRepository predictions = mock(PropertyValuePredictionRepository.class);
    private final SchoolAnalysisService schools = mock(SchoolAnalysisService.class);
    private final TransportationAnalysisService transports = mock(TransportationAnalysisService.class);
    private PropertyCompareServiceImpl service;

    @BeforeEach
    void setUp() {
        var valuation = new ValuationServiceImpl(mock(PropertyRepository.class), predictions,
            mock(ComparableService.class), new ObjectMapper());
        var stored = new PropertyValuePredictionServiceImpl(predictions,
            Mappers.getMapper(PropertyValuePredictionMapper.class), valuation, new ObjectMapper());
        service = new PropertyCompareServiceImpl(propertyService, stored, schools, transports);
        for (long id : new long[] {2L, 3L}) {
            PropertyDTO property = new PropertyDTO();
            property.setId(id);
            when(propertyService.getPropertyById(id)).thenReturn(property);
        }
        when(schools.getPropertySchoolAnalysisByIds(any())).thenReturn(List.of());
        when(transports.getPropertyTransportationAnalysisByIds(any())).thenReturn(List.of());
    }

    private static PropertyValuePrediction prediction(long propertyId, String status) {
        PropertyValuePrediction p = new PropertyValuePrediction();
        p.setPropertyId(propertyId);
        p.setValuationStatus(status);
        p.setStatusReasons("[]");
        p.setPredictedPrice(new BigDecimal("734031.06"));
        p.setPredictedPriceLow(new BigDecimal("438846.44"));
        p.setPredictedPriceHigh(new BigDecimal("1227766.50"));
        p.setConfidenceScore(74);
        p.setPredictionDate(LocalDate.of(2026, 6, 25));
        return p;
    }

    @Test
    @DisplayName("When a stored valuation has no status, then its column has no valuation and lists it as missing, "
        + "while a supported one is shown")
    void whenStatusNull_thenValuationMissing() {
        when(predictions.findByPropertyIdIn(List.of(2L, 3L)))
            .thenReturn(List.of(prediction(2L, null), prediction(3L, "supported")));
        PropertyCompareRequest request = new PropertyCompareRequest();
        request.setPropertyIds(List.of(2L, 3L));

        List<PropertyComparisonDTO> columns = service.compare(request).getProperties();

        assertThat(columns.get(0).getValuation()).isNull();
        assertThat(columns.get(0).getMissingFields()).contains("valuation");
        assertThat(columns.get(1).getValuation().predictedPrice()).isEqualTo(new BigDecimal("734031.06"));
        assertThat(columns.get(1).getValuation().confidenceScore()).isEqualTo(74);
        assertThat(columns.get(1).getMissingFields()).doesNotContain("valuation");
    }

    @Test
    @DisplayName("When the stored status is unsupported, then the stored value is not shown in the comparison")
    void whenUnsupported_thenValuationMissing() {
        when(predictions.findByPropertyIdIn(List.of(2L, 3L)))
            .thenReturn(List.of(prediction(2L, "unsupported"), prediction(3L, "limited")));
        PropertyCompareRequest request = new PropertyCompareRequest();
        request.setPropertyIds(List.of(2L, 3L));

        List<PropertyComparisonDTO> columns = service.compare(request).getProperties();

        assertThat(columns.get(0).getValuation()).isNull();
        assertThat(columns.get(0).getMissingFields()).contains("valuation");
        assertThat(columns.get(1).getValuation().predictedPrice()).isEqualTo(new BigDecimal("734031.06"));
    }
}
