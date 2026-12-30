package com.geointelli.ai.property.service.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Body of PUT /api/realtors/me/service-zips (SCRUM-251): the realtor's whole new list. Both fields are optional; an
 * empty or missing list on both sides clears the list. The owner is the bearer token, never a body field.
 *
 * @param zips     five-digit ZIP codes, stored as given (repeats are stored once)
 * @param counties county ids; each adds every ZIP area of the county in a state where the realtor is licensed
 */
@Schema(description = "The realtor's new service-ZIP list. At most 50 ZIPs after the counties are expanded.")
public record RealtorServiceZipsRequest(
        @Schema(description = "Five-digit ZIP codes", example = "[\"33101\", \"33130\"]")
        @Size(max = 200, message = "at most 200 entries")
        List<@NotNull(message = "must not contain null") @Pattern(regexp = "^[0-9]{5}$",
                message = "each ZIP must be five digits") String> zips,
        @Schema(description = "County ids (from the counties of the reference data); each adds its ZIPs",
                example = "[1]")
        @Size(max = 50, message = "at most 50 entries")
        List<@NotNull(message = "must not contain null") @Positive(message = "must be positive") Long> counties) {

    /** @return the ZIPs, never {@code null} */
    public List<String> zipsOrEmpty() { return zips == null ? List.of() : zips; }

    /** @return the county ids, never {@code null} */
    public List<Long> countiesOrEmpty() { return counties == null ? List.of() : counties; }
}
