package com.geointelli.ai.property.service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One value of the search's {@code sortBy} parameter (SCRUM-262).
 *
 * @param value       the {@code sortBy} value
 * @param label       name to show to the user
 * @param description what it sorts by
 */
@Schema(description = "One accepted sortBy value")
public record SearchSortOptionDTO(
        @Schema(example = "bedrooms") String value,
        @Schema(example = "Bedrooms") String label,
        String description) {
}
