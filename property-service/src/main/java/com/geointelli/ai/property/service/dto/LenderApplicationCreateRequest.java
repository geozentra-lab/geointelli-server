package com.geointelli.ai.property.service.dto;

import com.geointelli.ai.property.service.entity.LenderLoanType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/** Initial manual application; starts in DRAFT. requestedAmount is required and follows {@link LenderLoanAmount}. */
public record LenderApplicationCreateRequest(String applicantName, String applicantEmail, Long propertyId,
        @Schema(description = "Required. " + LenderLoanAmount.DESCRIPTION, minimum = "0", exclusiveMinimum = true,
            maximum = "" + LenderLoanAmount.MAX, example = "300000")
        @LenderLoanAmount BigDecimal requestedAmount,
        String currency, String notes, LenderLoanType loanType) {}

