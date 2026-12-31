package com.geointelli.ai.property.service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Paging of the property search (SCRUM-262).
 *
 * @param pageParam   query parameter of the page number
 * @param sizeParam   query parameter of the page size
 * @param firstPage   number of the first page
 * @param defaultSize page size when none is given
 * @param maxSize     largest accepted page size
 */
@Schema(description = "Page parameters of the property search")
public record SearchPagingDTO(
        @Schema(example = "page") String pageParam,
        @Schema(example = "size") String sizeParam,
        @Schema(example = "0") int firstPage,
        @Schema(example = "20") int defaultSize,
        @Schema(example = "100") int maxSize) {
}
