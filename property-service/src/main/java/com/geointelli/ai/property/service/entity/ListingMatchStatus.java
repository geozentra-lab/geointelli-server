package com.geointelli.ai.property.service.entity;

/**
 * Outcome of matching one imported listing to our properties (SCRUM-120). Only {@link #MATCHED} and
 * {@link #CONFLICT} carry a property link; every other outcome keeps the listing for review with a
 * {@link ListingMatchReason}.
 */
public enum ListingMatchStatus {
    /** The evidence points to exactly one property; the listing is linked to it. */
    MATCHED,
    /** The listing was linked earlier and the latest run points elsewhere: the link is kept for review. */
    CONFLICT,
    /** Several properties, or evidence that disagrees: nothing linked. */
    AMBIGUOUS,
    /** No property found with the listing's location: nothing linked. */
    UNMATCHED,
    /** The county, the town or reference data is missing, so no decision was possible: nothing linked. */
    UNRESOLVED
}
