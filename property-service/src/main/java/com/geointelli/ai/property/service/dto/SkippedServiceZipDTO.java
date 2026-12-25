package com.geointelli.ai.property.service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A ZIP of a requested county that was not stored because it lies in a state where the realtor holds no VERIFIED,
 * unexpired license (SCRUM-251). Only counties produce skipped ZIPs; a typed ZIP being added in such a state is
 * refused with 400, and a ZIP already stored is kept instead of skipped.
 *
 * @param zip        five-digit ZIP code
 * @param stateCode  the ZIP's state
 * @param countyId   the requested county the ZIP came from (the first one, when several)
 * @param countyName that county's name
 */
public record SkippedServiceZipDTO(
        @Schema(example = "31631") String zip,
        @Schema(example = "GA") String stateCode,
        long countyId,
        @Schema(example = "Hamilton") String countyName) {
}
