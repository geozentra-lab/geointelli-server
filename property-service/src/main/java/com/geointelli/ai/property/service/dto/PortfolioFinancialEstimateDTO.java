package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;

/**
 * Owner-reported estimate for the holdings that have no financial record in the period (SCRUM-244): the monthly rent
 * and loan payment entered on the holding, never added to the recorded totals.
 *
 * <p>{@code holdingsWithoutRent}: estimated holdings whose loan payment is counted but whose rent is unknown (occupancy
 * UNKNOWN, or RENTED without a monthly rent), so {@code cashFlow} leaves their rent out.
 * {@code holdingsWithoutAcquisitionDate}: estimated holdings without an acquisition date, estimated from
 * {@code fromDate}. {@code note} names both when they are not 0.
 */
public record PortfolioFinancialEstimateDTO(String status, String basis, BigDecimal rentIncome,
    BigDecimal loanPayments, BigDecimal cashFlow, long estimatedHoldings, long holdingsWithoutRecords,
    long holdingsWithoutRent, long holdingsWithoutAcquisitionDate, String note) {

    /** At least one holding without records has an owner-entered rent or loan payment in the period. */
    public static final String STATUS_ESTIMATED = "ESTIMATED";
    /** No holding needs or allows an estimate: every holding has records, or none has a rent or payment. */
    public static final String STATUS_NONE = "NONE";
    public static final String BASIS = "OWNER_REPORTED_ESTIMATE";
    /** First sentence of every note. */
    public static final String NOTE = "Estimated from the rent and loan payment you entered, "
        + "for properties without records in this period.";

    /** The note: {@link #NOTE}, then one sentence per kind of incomplete holding, only when there are some. */
    public static String note(long holdingsWithoutRent, long holdingsWithoutAcquisitionDate) {
        StringBuilder note = new StringBuilder(NOTE);
        if (holdingsWithoutRent > 0) {
            note.append(' ').append(properties(holdingsWithoutRent))
                .append(" a loan payment but no rent entered, so this cash flow does not include their rent.");
        }
        if (holdingsWithoutAcquisitionDate > 0) {
            note.append(' ').append(properties(holdingsWithoutAcquisitionDate))
                .append(" no purchase date, so the estimate starts at the beginning of the period.");
        }
        return note.toString();
    }

    private static String properties(long count) {
        return count == 1 ? "1 property has" : count + " properties have";
    }
}
