package com.geointelli.ai.property.service.enums;

/** Value type of one property-search filter in the search catalogue (SCRUM-262). */
public enum SearchFilterType {
    /** Free text. */
    TEXT,
    /** Whole number. */
    INTEGER,
    /** Number that may have decimals. */
    DECIMAL,
    /** {@code true} or {@code false}. */
    BOOLEAN,
    /** One of {@code allowedValues}. */
    ENUM,
    /** One or more of {@code allowedValues}, comma-separated. */
    ENUM_LIST
}
