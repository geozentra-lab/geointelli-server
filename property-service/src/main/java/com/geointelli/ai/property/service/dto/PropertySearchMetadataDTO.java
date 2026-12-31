package com.geointelli.ai.property.service.dto;

import java.util.List;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Catalogue of the options {@code GET /api/properties/search} accepts (SCRUM-262): the same for every caller, built
 * from the search's own rules without reading any data.
 *
 * @param filters filter parameters, grouped PLACE, PROPERTY, PRICE, in display order
 * @param ranges  min/max pairs among the filters
 * @param sort    accepted sort fields and directions
 * @param paging  page parameters and sizes
 * @param notes   rules that apply to the whole search
 */
@Schema(description = "Filters, ranges, sort options and paging the property search accepts")
public record PropertySearchMetadataDTO(
        List<SearchFilterDTO> filters,
        List<SearchRangeDTO> ranges,
        SearchSortDTO sort,
        SearchPagingDTO paging,
        List<String> notes) {
}
