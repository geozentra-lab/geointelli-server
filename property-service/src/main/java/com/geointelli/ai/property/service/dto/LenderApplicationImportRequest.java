package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import com.geointelli.ai.property.service.entity.LenderApplicationStage;
import com.geointelli.ai.property.service.entity.LenderLoanType;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Complete partner snapshots. Identity is organization + source + externalId; row order is significant. The rows are
 * deliberately not cascaded with {@code @Valid}: the import checks the constraints of each row on its own, so a broken
 * row is reported as REJECTED while the other rows still run.
 */
public record LenderApplicationImportRequest(String source, List<Row> rows) {
    public record Row(String externalId, String applicantName, String applicantEmail, Long propertyId,
        @Schema(description = "Required. " + LenderLoanAmount.DESCRIPTION, minimum = "0", exclusiveMinimum = true,
            maximum = "" + LenderLoanAmount.MAX, example = "300000")
        @LenderLoanAmount BigDecimal requestedAmount,
        String currency, LenderApplicationStage stage,
        @Schema(description = "At most requestedAmount. " + LenderLoanAmount.DESCRIPTION, minimum = "0",
            exclusiveMinimum = true, maximum = "" + LenderLoanAmount.MAX, example = "250000")
        @LenderLoanAmount BigDecimal approvedAmount,
        @Schema(description = "At most approvedAmount. " + LenderLoanAmount.DESCRIPTION, minimum = "0",
            exclusiveMinimum = true, maximum = "" + LenderLoanAmount.MAX, example = "240000")
        @LenderLoanAmount BigDecimal fundedAmount,
        Instant approvedAt, Instant fundedAt, String notes,  LenderLoanType loanType) {}
}

