package com.geointelli.ai.property.service.repository;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.geointelli.ai.property.service.entity.MarketGeographyLevel;

/**
 * The sale prices of one ZIP or county in one calendar month (SCRUM-220), as written to
 * {@code market_evidence_observations}.
 *
 * @param countyId           the county of a COUNTY row; for a ZIP row, the county with the most of its sales
 * @param medianPricePerSqft null when no sale of the month has a usable heated area
 */
public record RecordedSaleMonth(MarketGeographyLevel level, String code, long countyId, LocalDate month,
        int saleCount, BigDecimal medianPrice, BigDecimal averagePrice, BigDecimal medianPricePerSqft) {
}
