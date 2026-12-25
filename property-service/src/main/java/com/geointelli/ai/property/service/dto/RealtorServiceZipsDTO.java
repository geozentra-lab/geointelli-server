package com.geointelli.ai.property.service.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The realtor's service ZIPs (SCRUM-251), answer of GET and PUT /api/realtors/me/service-zips.
 *
 * @param zips    the stored ZIPs in ZIP order
 * @param count   number of stored ZIPs
 * @param maxZips the most ZIPs a realtor may store
 * @param skipped PUT only: ZIPs of the requested counties left out because they lie in a state without a valid
 *                license and were not stored yet; always empty on GET
 */
public record RealtorServiceZipsDTO(
        List<RealtorServiceZipDTO> zips,
        int count,
        @Schema(example = "50") int maxZips,
        List<SkippedServiceZipDTO> skipped) {
}
