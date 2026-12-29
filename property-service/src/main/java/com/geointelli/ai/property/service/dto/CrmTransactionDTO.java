package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import com.geointelli.ai.property.service.entity.CrmTransactionSide;
import com.geointelli.ai.property.service.entity.CrmTransactionStage;

/**
 * A manual deal record, not a payment or legal settlement instruction. salePrice, commissionPercent,
 * commissionAmount and side (SCRUM-243) are what the realtor entered, null when not entered; at most one of the two
 * commission fields is set.
 */
public record CrmTransactionDTO(Long id, String title, String description, CrmTransactionStage stage,
        Long clientId, Long leadId, Long propertyId, LocalDate expectedCloseDate, Instant closedAt,
        BigDecimal salePrice, BigDecimal commissionPercent, BigDecimal commissionAmount, CrmTransactionSide side,
        LocalDateTime createdAt, LocalDateTime updatedAt) {
}
