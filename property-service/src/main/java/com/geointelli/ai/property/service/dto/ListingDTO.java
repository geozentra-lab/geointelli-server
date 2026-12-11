package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.Instant;

/**
 * One stored listing (SCRUM-119) with its provenance: which import created it, which one changed it last, and when
 * the source records were collected.
 *
 * @param id            listing id
 * @param sourceCode    listing source
 * @param listing       the normalized values
 * @param collectedAt   newest collection time of a file that held the values stored now
 * @param lastSeenAt    newest collection time of a file that held this listing, with any values
 * @param firstImportId import that created the row
 * @param lastImportId  last import that changed the row
 * @param createdAt     when the row was created
 * @param updatedAt     when the row last changed
 */
public record ListingDTO(
        Long id,
        String sourceCode,
        ListingRecord listing,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant collectedAt,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant lastSeenAt,
        Long firstImportId,
        Long lastImportId,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant createdAt,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant updatedAt
) {
}
