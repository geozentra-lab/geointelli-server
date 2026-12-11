package com.geointelli.ai.property.service.entity;

import java.util.Locale;
import java.util.Optional;

/**
 * Status of a listing at the source (SCRUM-118 / SCRUM-119). The provider writes it in lower case
 * ({@code for_sale}); we store the upper-case name. {@link #FOR_RENT} is recognised but never stored: rentals are out
 * of scope for sale listings and are rejected by the import.
 */
public enum ListingStatus {
    FOR_SALE,
    PENDING,
    SOLD,
    /** Off the market, including homes that were never listed (tax-record-only records). */
    OFF_MARKET,
    FOR_RENT,
    OTHER;

    /**
     * The status of a provider value such as {@code for_sale}, in any letter case.
     *
     * @param value provider value
     * @return the status; empty when the value is not a known status
     */
    public static Optional<ListingStatus> fromProvider(String value) {
        String name = value.trim().toUpperCase(Locale.ROOT);
        for (ListingStatus status : values()) {
            if (status.name().equals(name)) {
                return Optional.of(status);
            }
        }
        return Optional.empty();
    }
}
