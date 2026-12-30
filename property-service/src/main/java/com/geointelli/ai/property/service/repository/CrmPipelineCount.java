package com.geointelli.ai.property.service.repository;

import java.math.BigDecimal;
import com.geointelli.ai.property.service.entity.CrmTransactionStage;

public interface CrmPipelineCount {
    CrmTransactionStage getStage();
    long getCount();
    /** SCRUM-243: sum of the sale prices in this stage; null when no deal of the stage has one. */
    BigDecimal getPriceSum();
    /** SCRUM-243: deals of this stage that have a sale price. */
    long getPricedCount();
}
