package com.geointelli.ai.property.service.entity;

/** Which party the realtor represents in a CRM deal (SCRUM-243). */
public enum CrmTransactionSide {
    /** The realtor represents the buyer. */
    BUYER,
    /** The realtor represents the seller. */
    SELLER,
    /** The realtor represents both buyer and seller. */
    BOTH
}
