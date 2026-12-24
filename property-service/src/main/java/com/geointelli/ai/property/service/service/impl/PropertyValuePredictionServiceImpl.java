package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.PropertyValuePredictionDTO;
import com.geointelli.ai.property.service.dto.ValuationResponse.Reason;
import com.geointelli.ai.property.service.entity.PropertyValuePrediction;
import com.geointelli.ai.property.service.exception.PropertyValuePredictionNotFoundException;
import com.geointelli.ai.property.service.mapper.PropertyValuePredictionMapper;
import com.geointelli.ai.property.service.repository.PropertyValuePredictionRepository;
import com.geointelli.ai.property.service.service.PropertyValuePredictionService;
import com.geointelli.ai.property.service.service.ValuationService;
import com.geointelli.ai.property.service.service.ValuationService.DisplayStatus;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RequiredArgsConstructor
@Service
@Data
@Slf4j
public class PropertyValuePredictionServiceImpl implements PropertyValuePredictionService {
    private final PropertyValuePredictionRepository propertyValuePredictionRepository;
    private final PropertyValuePredictionMapper propertyValuePredictionMapper;
    private final ValuationService valuationService;
    private final ObjectMapper objectMapper;

    @Override
    public PropertyValuePredictionDTO getPropertyValuePredictionById(Long propertyId) throws PropertyValuePredictionNotFoundException{
        PropertyValuePrediction prediction = propertyValuePredictionRepository.findByPropertyId(propertyId)
                .orElseThrow(() -> new PropertyValuePredictionNotFoundException("prediction value not found for property with id : " + propertyId));
        return toDto(prediction);
    }

    @Override
    public List<PropertyValuePredictionDTO> getPropertyValuePredictionByIds(List<Long> propertyIds) throws PropertyValuePredictionNotFoundException{
        log.info("--------removing duplicates--------------");
        List<Long> uniqueIds = propertyIds.stream().distinct().toList();
        List<PropertyValuePrediction> predictions =
            propertyValuePredictionRepository.findByPropertyIdIn(uniqueIds);

        if (predictions.isEmpty()) {
            throw new PropertyValuePredictionNotFoundException("No predictions found for given property ids");
        }
        return predictions.stream().map(this::toDto).toList();
    }

    /**
     * The stored prediction with the status and reasons the valuation endpoint reports for it. When that endpoint
     * shows no estimate (unsupported, which includes a missing or unknown stored status), only what it shows is
     * copied: the property and the method fields. The value, ranges, growth, forecasts, last sale and the other
     * model output stay null, as they are withheld there.
     */
    private PropertyValuePredictionDTO toDto(PropertyValuePrediction prediction) {
        DisplayStatus display = valuationService.displayStatus(prediction);
        PropertyValuePredictionDTO dto;
        if (display.estimateShown()) {
            dto = propertyValuePredictionMapper.toDTO(prediction);
            dto.setGrowthPercentage(calculateGrowthPercentage(prediction));
        } else {
            dto = new PropertyValuePredictionDTO();
            dto.setPropertyId(prediction.getPropertyId());
            dto.setValuationMethod(prediction.getValuationMethod());
            dto.setModelVersion(prediction.getModelVersion());
            dto.setPredictionDate(prediction.getPredictionDate());
            dto.setDataThrough(prediction.getDataThrough());
        }
        dto.setValuationStatus(display.status());
        dto.setStatusReasons(reasonCodes(display.reasons()));
        return dto;
    }

    /** JSON array of the reason codes, in the valuation endpoint's order. */
    private String reasonCodes(List<Reason> reasons) {
        try {
            return objectMapper.writeValueAsString(reasons.stream().map(Reason::code).toList());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Valuation reason codes could not be written as JSON", e);
        }
    }

    /**
     * One-year projected value change of a shown (supported or limited) estimate, not historical appreciation;
     * unavailable or nonpositive inputs remain null.
     */
    private BigDecimal calculateGrowthPercentage(PropertyValuePrediction prediction) {
        BigDecimal currentValue = prediction.getPredictedPrice();
        BigDecimal futureValue = prediction.getForecast1y();
        if (currentValue == null || currentValue.signum() <= 0
                || futureValue == null || futureValue.signum() <= 0) return null;
        return futureValue.subtract(currentValue).multiply(BigDecimal.valueOf(100))
            .divide(currentValue, 4, RoundingMode.HALF_UP);
    }
}
