package com.geointelli.ai.property.service.dto;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One ZIP of the realtor's service area (SCRUM-251).
 *
 * @param zip       five-digit ZIP code
 * @param stateCode the ZIP's state (the state holding most of its area)
 * @param counties  names of the counties the ZIP lies in that GeoZentra knows, in name order
 * @param active    whether the ZIP counts today: a VERIFIED, unexpired license in its state and the realtor role not
 *                  revoked. A ZIP that does not count is kept and counts again after a renewal
 * @param addedAt   when the ZIP was first added to the list
 */
public record RealtorServiceZipDTO(
        @Schema(example = "33101") String zip,
        @Schema(example = "FL") String stateCode,
        @Schema(example = "[\"Miami-Dade\"]") List<String> counties,
        boolean active,
        Instant addedAt) {
}
