package com.geointelli.ai.property.service.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonFormat;
/**
 * Current reported financing and supported market-value coverage, never acquisition-price substitutes.
 * {@code valuationSource} is {@link #VALUATION_SUPPORTED} when at least one holding has a value, otherwise
 * {@link #VALUATION_UNAVAILABLE}.
 */
public record PortfolioValueSummaryDTO(String currency,
    @JsonFormat(shape=JsonFormat.Shape.STRING) LocalDate asOfDate,
    PortfolioMetricDTO value, PortfolioMetricDTO debt, PortfolioMetricDTO equity,
    @JsonFormat(shape=JsonFormat.Shape.STRING) LocalDate oldestBalanceDate,
    @JsonFormat(shape=JsonFormat.Shape.STRING) LocalDate newestBalanceDate,
    @JsonFormat(shape=JsonFormat.Shape.STRING) LocalDateTime holdingsUpdatedAt,
    @JsonFormat(shape=JsonFormat.Shape.STRING) LocalDate oldestValuationDate,
    @JsonFormat(shape=JsonFormat.Shape.STRING) LocalDate newestValuationDate,
    List<String> valuationSources, String valuationSource, String debtSource, String note) {

    /** At least one holding has a supported market value. */
    public static final String VALUATION_SUPPORTED = "SUPPORTED_VALUATION_SERVICE";
    /** No holding has a supported market value. API values never carry a ticket number (SCRUM-244). */
    public static final String VALUATION_UNAVAILABLE = "UNAVAILABLE";
    /**
     * Short note an end user can read: no ticket numbers or technical details (SCRUM-244). The detailed rules
     * (missing values never counted as zero, reported balances used as entered, rounding) are in the Swagger docs.
     */
    public static final String NOTE = "Based on available estimates and your ownership share.";
}
