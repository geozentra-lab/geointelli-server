package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.geointelli.ai.property.service.entity.LenderApplicationStage;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Collateral and geographic exposure card of the lender dashboard (SCRUM-87 / SCRUM-115). Adds up the collateral
 * analysis (SCRUM-180 / SCRUM-181) of the organization's applications in progress: collateral value and LTV, where
 * the properties are, and what the FEMA sources say about those places. Missing values are counted apart, never as
 * 0 or as low risk. Informational only: no score, no threshold, not a credit decision.
 */
public record LenderCollateralExposureCardDTO(
        @Schema(description = "Organization the applications belong to", example = "42")
        Long organizationId,
        @Schema(description = "OK with at least one application analysed, EMPTY without applications, ERROR when "
                + "no application could be analysed (or when the composed dashboard could not load this card)",
                example = STATUS_OK)
        String status,
        @Schema(description = "Why the card failed; null unless status is ERROR")
        String error,
        @Schema(description = "When the card was built (UTC)")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Instant generatedAt,
        @Schema(description = "Stages counted: the applications in progress or funded; REJECTED and WITHDRAWN are "
                + "left out")
        List<LenderApplicationStage> includedStages,
        @Schema(description = "Applications of the organization in the included stages", example = "6")
        Long totalApplications,
        @Schema(description = "Applications analysed: the most recent ones, at most " + MAX_APPLICATIONS
                + ", without the failed ones", example = "6")
        Integer analyzedApplications,
        @Schema(description = "Applications whose analysis could not be read (removed while the card was built, or "
                + "an error); they are in no other figure", example = "0")
        Integer failedApplications,
        @Schema(description = "True when only the most recent " + MAX_APPLICATIONS + " applications were analysed")
        Boolean truncated,
        @Schema(description = "Currency of every amount", example = "USD")
        String currency,
        @Schema(description = "Collateral value and loan-to-value of the analysed applications")
        Collateral collateral,
        @Schema(description = "Where the collateral properties are, and which risk sources cover them")
        Geography geography,
        @Schema(description = "FEMA flood zone and National Risk Index rating of the collateral properties, counted "
                + "as published")
        RiskSummary riskSummary,
        @Schema(description = "How the figures are built")
        String note,
        @Schema(description = "Reminder that this is not a credit decision")
        String disclaimer
) {
    public static final String STATUS_OK = "OK";
    public static final String STATUS_EMPTY = "EMPTY";
    public static final String STATUS_ERROR = "ERROR";
    public static final int MAX_APPLICATIONS = 200;
    public static final String UNKNOWN = "UNKNOWN";

    /** Collateral value and LTV; the totals cover only the applications that have an LTV. */
    public record Collateral(
            @Schema(description = "Applications with an LTV from a supported valuation", example = "3")
            long applicationsWithLtv,
            @Schema(description = "Applications with an LTV from a limited valuation (see each analysis)",
                    example = "1")
            long applicationsWithLimitedLtv,
            @Schema(description = "Applications without an LTV; see missingValuation", example = "2")
            long applicationsWithoutLtv,
            @Schema(description = "Loan amounts of the applications with an LTV", example = "1250000.00")
            BigDecimal loanAmountWithLtv,
            @Schema(description = "Collateral values of the same applications", example = "1600000.00")
            BigDecimal collateralValueWithLtv,
            @Schema(description = "loanAmountWithLtv / collateralValueWithLtv x 100, two decimals; null when no "
                    + "application has an LTV", example = "78.13")
            BigDecimal aggregateLtvPercent,
            @Schema(description = "Applications by LTV band: UP_TO_60, 60_TO_80, 80_TO_100, OVER_100, 0 included")
            List<Count> ltvBands,
            @Schema(description = "Why the other applications have no LTV: NO_COLLATERAL_PROPERTY, "
                    + "COLLATERAL_PROPERTY_NOT_FOUND, VALUATION_UNAVAILABLE, INVALID_VALUATION, 0 included")
            List<Count> missingValuation) {}

    /** Location of the collateral and coverage of the risk sources. */
    public record Geography(
            @Schema(description = "Applications by county of the property, most loan amount first; state and "
                    + "county null when the property or its location is unknown")
            List<CountyExposure> byCounty,
            @Schema(description = "Applications by geography status of their analysis: AVAILABLE, PARTIAL, "
                    + "NO_COVERAGE, UNAVAILABLE, 0 included")
            List<Count> riskCoverage,
            @Schema(description = "Applications whose analysis lists the section in missingCoverage: FLOOD, "
                    + "HAZARDS, STORMS, 0 included")
            List<Count> missingCoverage) {}

    /** Risk values as published by FEMA; UNKNOWN when the value is missing, never read as low risk. */
    public record RiskSummary(
            @Schema(description = "IN_SPECIAL_FLOOD_HAZARD_AREA, OUTSIDE_SPECIAL_FLOOD_HAZARD_AREA or UNKNOWN, "
                    + "0 included")
            List<Exposure> flood,
            @Schema(description = "FEMA National Risk Index overall rating of the census tract: Very High, "
                    + "Relatively High, Relatively Moderate, Relatively Low, Very Low or UNKNOWN, 0 included")
            List<Exposure> hazardRating) {}

    /** Number of applications with one value. */
    public record Count(
            @Schema(description = "Value counted", example = "60_TO_80") String value,
            @Schema(description = "Number of applications", example = "2") long count) {}

    /** Applications and loan amount with one value. */
    public record Exposure(
            @Schema(description = "Value counted", example = "IN_SPECIAL_FLOOD_HAZARD_AREA") String value,
            @Schema(description = "Number of applications", example = "2") long applications,
            @Schema(description = "Sum of their loan amounts", example = "600000.00") BigDecimal loanAmount) {}

    /** Applications and loan amount in one county. */
    public record CountyExposure(
            @Schema(description = "State code; null when unknown", example = "FL") String state,
            @Schema(description = "County; null when unknown", example = "Miami-Dade") String county,
            @Schema(description = "Number of applications", example = "3") long applications,
            @Schema(description = "Sum of their loan amounts", example = "900000.00") BigDecimal loanAmount) {}
}
