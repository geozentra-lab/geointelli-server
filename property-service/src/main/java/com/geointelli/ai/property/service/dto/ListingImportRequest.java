package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/**
 * One file of the listing collector to import (SCRUM-119): the raw records exactly as the collector saved them, one
 * JSON object per home, with the source they come from and when they were collected.
 *
 * @param sourceCode  listing source of SCRUM-118, for example REALTOR_COM; it must be AUTHORIZED
 * @param fileName    name of the collector file, kept for provenance; optional
 * @param collectedAt when the collector fetched the file from the source; not in the future
 * @param records     raw provider records, at most {@code ListingImportService.MAX_RECORDS}
 */
public record ListingImportRequest(
        @Schema(description = "Listing source code; the source must be AUTHORIZED", example = "REALTOR_COM")
        String sourceCode,
        @Schema(description = "Collector file name, for provenance", example = "miami_33136_2026-11-20.json")
        String fileName,
        @Schema(description = "When the collector fetched the records (UTC)", example = "2026-11-20T08:00:00Z")
        Instant collectedAt,
        @Schema(description = "Raw provider records, one JSON object per home, as saved by the collector")
        List<JsonNode> records
) {
}
