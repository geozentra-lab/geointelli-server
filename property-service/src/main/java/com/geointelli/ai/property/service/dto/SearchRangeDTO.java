package com.geointelli.ai.property.service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A minimum and maximum filter that work as one range (SCRUM-262). Either end may be given alone; when both are
 * given the minimum must not exceed the maximum.
 *
 * @param name        range name
 * @param label       name to show to the user
 * @param minParam    query parameter of the lower end
 * @param maxParam    query parameter of the upper end
 * @param unit        unit of both ends, or {@code null}
 * @param inclusive   always true: a value equal to an end matches
 * @param description what the range filters by
 */
@Schema(description = "A min/max pair of search filters; both ends inclusive")
public record SearchRangeDTO(
        @Schema(example = "bedrooms") String name,
        @Schema(example = "Bedrooms") String label,
        @Schema(example = "minBedrooms") String minParam,
        @Schema(example = "maxBedrooms") String maxParam,
        @Schema(nullable = true) String unit,
        @Schema(example = "true") boolean inclusive,
        String description) {
}
