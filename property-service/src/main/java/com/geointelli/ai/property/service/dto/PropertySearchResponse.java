package com.geointelli.ai.property.service.dto;

import java.util.List;

/**
 * One page of a property search.
 *
 * @param totalElements      number of matches; a lower bound when {@code totalElementsExact} is false
 * @param totalElementsExact false when there are more matches than were counted (SCRUM-223): a search counts at most
 *                           10,000 matches, or up to the requested page when it lies further, plus one to know there
 *                           are more. {@code totalPages} and {@code last} then still offer the next page.
 */
public record PropertySearchResponse(
        List<PropertySearchItem> content, int page, int size,
        long totalElements, boolean totalElementsExact, long totalPages, boolean first, boolean last) {
}
