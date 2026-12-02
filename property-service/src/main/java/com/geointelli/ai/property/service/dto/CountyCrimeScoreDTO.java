package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.entity.CountyCrimeScore;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Crime score of one county (SCRUM-207), with its source and date. It covers the whole county and is never the risk of
 * one address. A county without a published figure is NO_DATA with null values, never 0 or a low score.
 */
public record CountyCrimeScoreDTO(
        @Schema(description = "County", example = "1")
        Long countyId,
        @Schema(description = "County name", example = "Miami-Dade")
        String countyName,
        @Schema(description = "State code", example = "FL")
        String stateCode,
        @Schema(description = "Geography the score describes: always the whole county", example = LEVEL_COUNTY)
        String geographyLevel,
        @Schema(description = "AVAILABLE, or NO_DATA when the county has no published figure (not evidence of low "
                + "crime)", example = STATUS_AVAILABLE)
        String status,
        @Schema(description = "0 to 100: share of the state's counties whose sourceValue is lower than or equal to "
                + "this county's, x 100. Ranked from the source's values, not published by the source. Higher means "
                + "more reported crime; null when NO_DATA", example = "89.55")
        BigDecimal score,
        @Schema(description = "Rating label given by the source; null when it gives none", example = "Low")
        String ratingLabel,
        @Schema(description = "Value published by the source; null when NO_DATA or equal to the score",
                example = "2859.58")
        BigDecimal sourceValue,
        @Schema(description = "Scale of sourceValue", example = "Index crimes per 100,000 residents")
        String sourceScale,
        @Schema(description = "Source of sourceValue; null when NO_DATA",
                example = "Florida Department of Law Enforcement, Total Index Crime by County")
        String sourceName,
        @Schema(description = "Source URL; null when NO_DATA")
        String sourceUrl,
        @Schema(description = "Year the figures describe; null when NO_DATA", example = "2020")
        Integer dataYear,
        @Schema(description = "Day the figures were collected from the source; null when NO_DATA",
                example = "2026-11-30")
        @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate collectedOn,
        @Schema(description = "How the score was obtained; null when NO_DATA", example = "fdle-rate-percentile-v1")
        String methodVersion,
        @Schema(description = "How to read the score", example = NOTE_COUNTY_LEVEL)
        String note
) {
    public static final String LEVEL_COUNTY = "COUNTY";
    public static final String STATUS_AVAILABLE = "AVAILABLE";
    public static final String STATUS_NO_DATA = "NO_DATA";

    public static final String NOTE_COUNTY_LEVEL = "County-wide figure; not the risk of a specific address.";
    public static final String NOTE_NO_DATA =
            "No published crime figure for this county; this is not evidence of low crime.";

    /** The stored score of a county. */
    public static CountyCrimeScoreDTO available(County county, CountyCrimeScore row) {
        return new CountyCrimeScoreDTO(county.getId(), county.getName(), county.getState().getCode(), LEVEL_COUNTY,
                STATUS_AVAILABLE, row.getScore(), row.getRatingLabel(), row.getSourceValue(), row.getSourceScale(),
                row.getSourceName(), row.getSourceUrl(), row.getDataYear(), row.getCollectedOn(),
                row.getMethodVersion(), NOTE_COUNTY_LEVEL);
    }

    /** A county without a published figure. */
    public static CountyCrimeScoreDTO noData(County county) {
        return new CountyCrimeScoreDTO(county.getId(), county.getName(), county.getState().getCode(), LEVEL_COUNTY,
                STATUS_NO_DATA, null, null, null, null, null, null, null, null, null, NOTE_NO_DATA);
    }
}
