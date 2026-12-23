package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;

/**
 * Owner-reported estimate for the holdings that have no financial record in the period (SCRUM-244): the monthly rent
 * and loan payment entered on the holding, never added to the recorded totals.
 */
public record PortfolioFinancialEstimateDTO(String status, String basis, BigDecimal rentIncome,
    BigDecimal loanPayments, BigDecimal cashFlow, long estimatedHoldings, long holdingsWithoutRecords, String note) {

    /** At least one holding without records has an owner-entered rent or loan payment in the period. */
    public static final String STATUS_ESTIMATED = "ESTIMATED";
    /** No holding needs or allows an estimate: every holding has records, or none has a rent or payment. */
    public static final String STATUS_NONE = "NONE";
    public static final String BASIS = "OWNER_REPORTED_ESTIMATE";
    public static final String NOTE = "Estimated from the rent and loan payment you entered, "
        + "for properties without records in this period.";
}
