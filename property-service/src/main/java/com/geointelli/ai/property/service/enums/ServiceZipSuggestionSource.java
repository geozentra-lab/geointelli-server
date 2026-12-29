package com.geointelli.ai.property.service.enums;

/**
 * Where a suggested service ZIP comes from (SCRUM-253), in the order suggestions are given: a deal is the strongest
 * sign that the realtor works in a ZIP, a target county is the realtor's own choice, and a lead comes last because
 * leads arrive from lists that ignored location.
 */
public enum ServiceZipSuggestionSource {
    /** The ZIP of the property of one of the realtor's deals ({@code crm_transactions}). */
    DEAL,
    /** A ZIP area of one of the realtor's target counties ({@code user_target_counties}). */
    TARGET_COUNTY,
    /** The ZIP of the property of one of the realtor's leads ({@code crm_leads}). */
    LEAD
}
