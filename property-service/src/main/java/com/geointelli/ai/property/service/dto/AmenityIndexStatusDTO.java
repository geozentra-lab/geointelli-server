package com.geointelli.ai.property.service.dto;

import java.time.Instant;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.geointelli.ai.property.service.enums.Amenity;
import com.geointelli.ai.property.service.service.AmenityIndexService.Status;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The rebuilds of the amenity index on the server that answers (each server keeps its own), for
 * {@code GET /api/admin/amenity-index/status} and {@code POST /api/admin/amenity-index/refresh}.
 *
 * @param running        a rebuild is running now
 * @param lastStartedAt  start of the last rebuild; null when none ran since the server started
 * @param lastFinishedAt end of the last finished rebuild; null when none finished
 * @param lastOutcome    SUCCESS, SKIPPED (another server was rebuilding) or FAILED; null when none finished
 * @param properties     properties written per amenity by the last successful rebuild; empty when none
 * @param lastError      why the last rebuild failed; null unless it failed
 */
public record AmenityIndexStatusDTO(
    @Schema(description = "A rebuild is running now on this server", example = "false") boolean running,
    @Schema(description = "Start of the last rebuild on this server; null when none ran since it started",
        example = "2026-12-31T09:00:00Z")
    @JsonFormat(shape = JsonFormat.Shape.STRING) Instant lastStartedAt,
    @Schema(description = "End of the last finished rebuild; null when none finished",
        example = "2026-12-31T09:05:12Z")
    @JsonFormat(shape = JsonFormat.Shape.STRING) Instant lastFinishedAt,
    @Schema(description = "SUCCESS, SKIPPED (another server was rebuilding, or migration V78 is not applied) or "
        + "FAILED (the previous rows stay); null when none finished", example = "SUCCESS") String lastOutcome,
    @Schema(description = "Properties written per amenity by the last successful rebuild",
        example = "{\"POOL\": 1829640, \"GARAGE\": 1843453}") Map<Amenity, Integer> properties,
    @Schema(description = "Why the last rebuild failed; null unless it failed") String lastError) {

    /** The service's status as the API shows it. */
    public static AmenityIndexStatusDTO from(Status status) {
        return new AmenityIndexStatusDTO(status.running(), status.lastStartedAt(), status.lastFinishedAt(),
            status.lastOutcome() == null ? null : status.lastOutcome().name(), status.properties(),
            status.lastError());
    }
}
