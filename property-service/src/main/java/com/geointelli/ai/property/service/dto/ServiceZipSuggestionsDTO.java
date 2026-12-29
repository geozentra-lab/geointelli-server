package com.geointelli.ai.property.service.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Suggested service ZIPs of the current realtor (SCRUM-253), answer of
 * {@code GET /api/realtors/me/service-zips/suggestions}.
 *
 * @param suggestions deal ZIPs (newest deal first), then target-county ZIPs (in the profile's county order), then
 *                    lead ZIPs (newest lead first); only in states where the realtor holds a VERIFIED, unexpired
 *                    license, never a ZIP already in the service list, each ZIP once
 * @param count       number of suggestions
 * @param limit       the most suggestions given
 */
public record ServiceZipSuggestionsDTO(
        List<ServiceZipSuggestionDTO> suggestions,
        int count,
        @Schema(example = "50") int limit) {
}
