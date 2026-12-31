package com.geointelli.ai.property.service.dto;

import java.util.List;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Sorting of the property search (SCRUM-262).
 *
 * @param sortByParam      query parameter naming the sort field
 * @param directionParam   query parameter naming the direction
 * @param fields           accepted {@code sortBy} values, in display order
 * @param directions       accepted directions
 * @param defaultSortBy    sort field when none is given
 * @param defaultDirection direction when none is given
 * @param description      how ties and missing values are ordered
 */
@Schema(description = "Accepted sort fields and directions")
public record SearchSortDTO(
        @Schema(example = "sortBy") String sortByParam,
        @Schema(example = "direction") String directionParam,
        List<SearchSortOptionDTO> fields,
        List<String> directions,
        @Schema(example = "id") String defaultSortBy,
        @Schema(example = "asc") String defaultDirection,
        String description) {
}
