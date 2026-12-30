package com.geointelli.ai.property.service.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import com.geointelli.ai.property.service.entity.HoldingFinancingType;
import com.geointelli.ai.property.service.entity.HoldingOccupancyStatus;

/**
 * Owner-entered monthly rent and loan payment of one holding, with the dates that bound them, read without loading
 * the property (SCRUM-244). Any amount or date may be null.
 */
public record HoldingEstimateFacts(Long holdingId, BigDecimal share, HoldingOccupancyStatus occupancy,
    BigDecimal monthlyRent, HoldingFinancingType financingType, BigDecimal monthlyPayment,
    LocalDate acquisitionDate, LocalDate leaseStartDate, LocalDate leaseEndDate) {}
