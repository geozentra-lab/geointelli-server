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
    /**
     * {@code property_id} or {@code listing_id} longer than 40 characters, or an identifier sent as a JSON number
     * that is not a whole number or too large to be read exactly.
     */
    INVALID_IDENTIFIER,
    /** No {@code status}. */
    MISSING_STATUS,
    /** A {@code status} that is not one of the provider's values. */
    UNKNOWN_STATUS,
    /** {@code status} {@code for_rent}: rentals are out of scope for sale listings. */
    RENTAL_OUT_OF_SCOPE,
    /** A price or fee that is not a finite number, negative, too large or with an absurd exponent ({@code 1e999}). */
    INVALID_PRICE,
    /** A text longer than its column, for example an MLS number over 40 characters. */
    TEXT_TOO_LONG,
    /** A text holding a NUL character (U+0000), which the database cannot store. */
    INVALID_TEXT,
    /** A date that cannot be read, or outside the years 1800 to 2200. */
    INVALID_DATE,
    /** A count (beds, square feet, year...) that is not a whole number, negative or absurdly large. */
    INVALID_NUMBER,
    /** No 5-digit county FIPS code, a ZIP code that is not 5 digits, or coordinates out of range. */
    INVALID_LOCATION,
    /** A county that is not one of ours: the market is not supported. */
    UNSUPPORTED_COUNTY,
    /**
     * Another record of the same file has the same source identifiers. The one updated last at the source
     * ({@code last_update_date}) is kept; when the dates are equal or unknown, the first one in the file.
     */
    DUPLICATE_IN_FILE
}
