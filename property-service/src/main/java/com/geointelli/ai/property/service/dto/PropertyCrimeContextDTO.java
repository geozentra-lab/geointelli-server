package com.geointelli.ai.property.service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Crime section of the property location intelligence (SCRUM-207): the score of the property's county, never a score
 * of the property itself.
 */
public record PropertyCrimeContextDTO(
        @Schema(description = "Internal ID of the property", example = "42")
        Long propertyId,
        @Schema(description = "AVAILABLE, or NO_DATA when the property has no county or its county has no published "
                + "figure", example = CountyCrimeScoreDTO.STATUS_AVAILABLE)
        String status,
        @Schema(description = "Geography the score describes: always the whole county",
                example = CountyCrimeScoreDTO.LEVEL_COUNTY)
        String geographyLevel,
        @Schema(description = "Score of the property's county, with its source and date; null when the property has "
                + "no county")
        CountyCrimeScoreDTO county,
        @Schema(description = "How to read the section", example = CountyCrimeScoreDTO.NOTE_COUNTY_LEVEL)
        String note
) {
    public static final String NOTE_NO_COUNTY =
            "No county is recorded for this property; this is not evidence of low crime.";

    /** The property's county, with or without a published figure. */
    public static PropertyCrimeContextDTO of(Long propertyId, CountyCrimeScoreDTO county) {
        return new PropertyCrimeContextDTO(propertyId, county.status(), CountyCrimeScoreDTO.LEVEL_COUNTY, county,
                county.note());
    }

    /** A property without a county. */
    public static PropertyCrimeContextDTO noCounty(Long propertyId) {
        return new PropertyCrimeContextDTO(propertyId, CountyCrimeScoreDTO.STATUS_NO_DATA,
                CountyCrimeScoreDTO.LEVEL_COUNTY, null, NOTE_NO_COUNTY);
    }
}
