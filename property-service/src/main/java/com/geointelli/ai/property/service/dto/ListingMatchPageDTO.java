package com.geointelli.ai.property.service.dto;

import java.util.List;

/**
 * One page of stored matching outcomes (SCRUM-120).
 *
 * @param content       the outcomes of this page, most recently checked first
 * @param page          page number, from 0
 * @param size          most outcomes per page
 * @param totalElements outcomes matching the filters
 * @param totalPages    pages for those outcomes
 */
public record ListingMatchPageDTO(List<ListingMatchDTO> content, int page, int size, long totalElements,
                                  int totalPages) {
}
