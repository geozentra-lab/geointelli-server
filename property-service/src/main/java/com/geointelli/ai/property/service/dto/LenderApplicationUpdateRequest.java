package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.geointelli.ai.property.service.entity.LenderApplicationStage;
import com.geointelli.ai.property.service.entity.LenderLoanType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/**
 * Omitted fields stay unchanged; optional email, property and notes may be explicitly cleared. Supplied amounts follow
 * {@link LenderLoanAmount}; omitted amounts are not checked, so a stored amount above the limit stays editable.
 */
@Getter
public class LenderApplicationUpdateRequest {
    private String applicantName;
    @JsonIgnore private boolean applicantNameProvided;
    @JsonSetter public void setApplicantName(String value) { applicantName = value; applicantNameProvided = true; }
    private String applicantEmail;
    @JsonIgnore private boolean applicantEmailProvided;
    @JsonSetter public void setApplicantEmail(String value) { applicantEmail = value; applicantEmailProvided = true; }
    private Long propertyId;
    @JsonIgnore private boolean propertyIdProvided;
    @JsonSetter public void setPropertyId(Long value) { propertyId = value; propertyIdProvided = true; }
    @Schema(description = "Cannot be cleared. " + LenderLoanAmount.DESCRIPTION, minimum = "0", exclusiveMinimum = true,
        maximum = "" + LenderLoanAmount.MAX, example = "300000")
    @LenderLoanAmount private BigDecimal requestedAmount;
    @JsonIgnore private boolean requestedAmountProvided;
    @JsonSetter public void setRequestedAmount(BigDecimal value) { requestedAmount = value; requestedAmountProvided = true; }
    private String currency;
    @JsonIgnore private boolean currencyProvided;
    @JsonSetter public void setCurrency(String value) { currency = value; currencyProvided = true; }
    private LenderApplicationStage stage;
    @JsonIgnore private boolean stageProvided;
    @JsonSetter public void setStage(LenderApplicationStage value) { stage = value; stageProvided = true; }
    @Schema(description = "At most requestedAmount. " + LenderLoanAmount.DESCRIPTION, minimum = "0",
        exclusiveMinimum = true, maximum = "" + LenderLoanAmount.MAX, example = "250000")
    @LenderLoanAmount private BigDecimal approvedAmount;
    @JsonIgnore private boolean approvedAmountProvided;
    @JsonSetter public void setApprovedAmount(BigDecimal value) { approvedAmount = value; approvedAmountProvided = true; }
    @Schema(description = "At most approvedAmount. " + LenderLoanAmount.DESCRIPTION, minimum = "0",
        exclusiveMinimum = true, maximum = "" + LenderLoanAmount.MAX, example = "240000")
    @LenderLoanAmount private BigDecimal fundedAmount;
    @JsonIgnore private boolean fundedAmountProvided;
    @JsonSetter public void setFundedAmount(BigDecimal value) { fundedAmount = value; fundedAmountProvided = true; }
    private LenderLoanType loanType;
    @JsonIgnore private boolean loanTypeProvided;
    @JsonSetter public void setLoanType(LenderLoanType value) { loanType = value; loanTypeProvided = true; }
    private String notes;
    @JsonIgnore private boolean notesProvided;
    @JsonSetter public void setNotes(String value) { notes = value; notesProvided = true; }
}

