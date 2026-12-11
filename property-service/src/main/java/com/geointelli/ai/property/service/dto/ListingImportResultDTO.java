package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/**
 * Result of one listing import (SCRUM-119). read = created + updated + unchanged + older + rejected.
 *
 * @param importId            id of the row in listing_imports
 * @param sourceCode          listing source
 * @param fileName            collector file name, as sent
 * @param collectedAt         when the collector fetched the records
 * @param importedAt          when the import was stored
 * @param importedBy          user who ran the import
 * @param read                records in the request
 * @param created             new listings
 * @param updated             stored listings whose values changed
 * @param unchanged           stored listings that already had these values; nothing written
 * @param older               records not written because the stored listing was updated later at the source
 * @param rejected            records not stored, see rejectionCounts
 * @param rejectionCounts     rejected records by reason, every reason listed, 0 included
 * @param rejections          the first rejected records with their position in the file
 * @param rejectionsTruncated true when more records were rejected than listed in rejections
 */
public record ListingImportResultDTO(
        Long importId,
        String sourceCode,
        String fileName,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant collectedAt,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant importedAt,
        String importedBy,
        int read,
        int created,
        int updated,
        int unchanged,
        int older,
        int rejected,
        List<ReasonCount> rejectionCounts,
        List<Rejection> rejections,
        boolean rejectionsTruncated
) {
    /** Number of records rejected for one reason. */
    public record ReasonCount(
            @Schema(example = "MISSING_PROPERTY_ID") String reason,
            @Schema(example = "3") int count) {}

    /** One rejected record. */
    public record Rejection(
            @Schema(description = "Position of the record in the request, from 0", example = "17") int index,
            @Schema(description = "property_id of the record, when it has one", example = "9876543210")
            String sourcePropertyId,
            @Schema(description = "listing_id of the record, when it has one", example = "2971234567")
            String sourceListingId,
            @Schema(example = "INVALID_PRICE") String reason,
            @Schema(description = "Which field and value", example = "list_price is negative: -5")
            String detail) {}
}
