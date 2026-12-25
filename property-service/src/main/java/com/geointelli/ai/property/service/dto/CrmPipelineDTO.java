package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import com.geointelli.ai.property.service.entity.CrmTransactionStage;

/**
 * Every supported stage is present, including zero-count stages.
 *
 * @param total                 all deals of the user
 * @param stages                deals by stage
 * @param openPipelineValue     SCRUM-243: sum of the sale prices of the open deals (PROSPECT, VIEWING, OFFER,
 *                              UNDER_CONTRACT); deals without a price add nothing; 0.00 when there is none
 * @param openDealsWithoutPrice SCRUM-243: open deals without a sale price, so the value is known to be partial
 * @param asOf                  when the counts were read
 */
public record CrmPipelineDTO(long total, Map<CrmTransactionStage, Long> stages, BigDecimal openPipelineValue,
        long openDealsWithoutPrice, Instant asOf) {
}
