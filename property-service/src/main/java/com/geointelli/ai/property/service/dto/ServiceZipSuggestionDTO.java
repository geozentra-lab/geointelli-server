package com.geointelli.ai.property.service.dto;

import java.util.List;

import com.geointelli.ai.property.service.enums.ServiceZipSuggestionSource;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One suggested service ZIP (SCRUM-253). Nothing is stored: the realtor adds it through
 * {@code PUT /api/realtors/me/service-zips}.
 *
 * @param zip       five-digit ZIP code
 * @param stateCode the ZIP's state (the state holding most of its area)
 * @param counties  names of the counties the ZIP lies in that GeoZentra knows, in name order
 * @param source    where the suggestion comes from; a ZIP found by several sources is given once, with the first
 * @param sourceId  the id of that deal ({@code crm_transactions}), county ({@code counties}) or lead
 *                  ({@code crm_leads})
 * @param reason    a short text for the screen: the deal or lead title, or the county name
 */
public record ServiceZipSuggestionDTO(
        @Schema(example = "33131") String zip,
        @Schema(example = "FL") String stateCode,
        @Schema(example = "[\"Miami-Dade\"]") List<String> counties,
        @Schema(example = "DEAL") ServiceZipSuggestionSource source,
        @Schema(example = "42") long sourceId,
        @Schema(example = "Deal: Brickell condo sale") String reason) {
}
