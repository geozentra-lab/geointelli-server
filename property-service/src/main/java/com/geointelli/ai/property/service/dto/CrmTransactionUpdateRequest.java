package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.geointelli.ai.property.service.entity.CrmTransactionSide;
import com.geointelli.ai.property.service.entity.CrmTransactionStage;
import lombok.Getter;

/**
 * Associations stay fixed; description, expectedCloseDate and the SCRUM-243 price, commission and side can be
 * explicitly cleared with null.
 */
@Getter
public class CrmTransactionUpdateRequest {
    private String title;
    private String description;
    private LocalDate expectedCloseDate;
    private CrmTransactionStage stage;
    private BigDecimal salePrice;
    private BigDecimal commissionPercent;
    private BigDecimal commissionAmount;
    private CrmTransactionSide side;
    @JsonIgnore private boolean titleProvided;
    @JsonIgnore private boolean descriptionProvided;
    @JsonIgnore private boolean expectedCloseDateProvided;
    @JsonIgnore private boolean stageProvided;
    @JsonIgnore private boolean salePriceProvided;
    @JsonIgnore private boolean commissionPercentProvided;
    @JsonIgnore private boolean commissionAmountProvided;
    @JsonIgnore private boolean sideProvided;
    @JsonSetter public void setTitle(String value) { title = value; titleProvided = true; }
    @JsonSetter public void setDescription(String value) { description = value; descriptionProvided = true; }
    @JsonSetter public void setExpectedCloseDate(LocalDate value) { expectedCloseDate = value; expectedCloseDateProvided = true; }
    @JsonSetter public void setStage(CrmTransactionStage value) { stage = value; stageProvided = true; }
    @JsonSetter public void setSalePrice(BigDecimal value) { salePrice = value; salePriceProvided = true; }
    @JsonSetter public void setCommissionPercent(BigDecimal value) { commissionPercent = value; commissionPercentProvided = true; }
    @JsonSetter public void setCommissionAmount(BigDecimal value) { commissionAmount = value; commissionAmountProvided = true; }
    @JsonSetter public void setSide(CrmTransactionSide value) { side = value; sideProvided = true; }
}
