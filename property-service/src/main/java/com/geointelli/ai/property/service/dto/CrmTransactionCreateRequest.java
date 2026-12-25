package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import com.geointelli.ai.property.service.entity.CrmTransactionSide;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * A deal requires an owned contact and an existing property; lead linkage is optional. Price, commission and side
 * (SCRUM-243) are optional and entered by the realtor; the commission is a percent or an amount, never both.
 */
public record CrmTransactionCreateRequest(@NotBlank @Size(max = 160) String title,
        @Size(max = 2000) String description, @NotNull @Positive Long clientId,
        @Positive Long leadId, @NotNull @Positive Long propertyId, LocalDate expectedCloseDate,
        @DecimalMin(value = "0", inclusive = false) @DecimalMax(MAX_AMOUNT) @Digits(integer = 10, fraction = 2)
        BigDecimal salePrice,
        @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal commissionPercent,
        @DecimalMin("0") @DecimalMax(MAX_AMOUNT) @Digits(integer = 10, fraction = 2) BigDecimal commissionAmount,
        CrmTransactionSide side) {

    /** Highest sale price and commission amount accepted, in dollars; V73 checks the same bound. */
    public static final String MAX_AMOUNT = "1000000000";
}
