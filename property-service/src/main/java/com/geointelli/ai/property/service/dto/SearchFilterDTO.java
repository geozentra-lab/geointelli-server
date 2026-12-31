package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.util.List;
import com.geointelli.ai.property.service.enums.SearchFilterType;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One query parameter of {@code GET /api/properties/search} (SCRUM-262).
 *
 * @param name          query parameter name, as the search reads it
 * @param label         name to show to the user
 * @param group         PLACE, PROPERTY or PRICE
 * @param type          value type
 * @param unit          unit of the value (USD, SQFT, YEAR, DEGREES), or {@code null}
 * @param allowedValues accepted values of an ENUM or ENUM_LIST filter, in display order; empty otherwise
 * @param min           lowest accepted value (inclusive), or {@code null} when not bounded
 * @param max           highest accepted value (inclusive), or {@code null} when not bounded
 * @param maxLength     longest accepted text, or {@code null}
 * @param maxItems      most values of an ENUM_LIST, or {@code null}
 * @param requires      other parameters that must be given with this one; empty when it stands alone
 * @param example       a value the search accepts
 * @param description   what the filter keeps
 */
@Schema(description = "One query parameter of GET /api/properties/search")
public record SearchFilterDTO(
        @Schema(example = "minBedrooms") String name,
        @Schema(example = "Bedrooms (minimum)") String label,
        @Schema(example = "PROPERTY") String group,
        SearchFilterType type,
        @Schema(example = "SQFT", nullable = true) String unit,
        List<String> allowedValues,
        @Schema(example = "0", nullable = true) BigDecimal min,
        @Schema(nullable = true) BigDecimal max,
        @Schema(nullable = true) Integer maxLength,
        @Schema(nullable = true) Integer maxItems,
        List<String> requires,
        @Schema(example = "3") String example,
        String description) {
}
