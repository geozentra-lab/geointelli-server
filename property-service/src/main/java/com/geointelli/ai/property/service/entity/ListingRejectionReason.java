package com.geointelli.ai.property.service.entity;

/**
 * Why the listing import (SCRUM-119) did not store a record. A rejected record is counted with its reason and the
 * import goes on with the next record; nothing is guessed or replaced by 0.
 */
public enum ListingRejectionReason {
    /** The record is not a JSON object. */
    NOT_AN_OBJECT,
    /** No {@code property_id}: the record cannot be identified. */
    MISSING_PROPERTY_ID,
    /** {@code property_id} or {@code listing_id} longer than 40 characters. */
    INVALID_IDENTIFIER,
    /** No {@code status}. */
    MISSING_STATUS,
    /** A {@code status} that is not one of the provider's values. */
    UNKNOWN_STATUS,
    /** {@code status} {@code for_rent}: rentals are out of scope for sale listings. */
    RENTAL_OUT_OF_SCOPE,
    /** A price or fee that is not a number, negative or too large. */
    INVALID_PRICE,
    /** A text longer than its column, for example an MLS number over 40 characters. */
    TEXT_TOO_LONG,
    /** A date that cannot be read. */
    INVALID_DATE,
    /** A count (beds, square feet, year...) that is not a whole number, or negative. */
    INVALID_NUMBER,
    /** No 5-digit county FIPS code, a ZIP code that is not 5 digits, or coordinates out of range. */
    INVALID_LOCATION,
    /** A county that is not one of ours: the market is not supported. */
    UNSUPPORTED_COUNTY,
    /** The same source identifiers appear earlier in the same file; the first one is kept. */
    DUPLICATE_IN_FILE
}
