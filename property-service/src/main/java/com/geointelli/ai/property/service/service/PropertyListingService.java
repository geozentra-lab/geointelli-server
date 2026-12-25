package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.PropertyListingsDTO;

/**
 * Reads the listing of a property (SCRUM-121, story SCRUM-51) from the stored listings (SCRUM-119) linked to it by
 * SCRUM-120, with its asking-price and status history (SCRUM-122). No listing provider is contacted.
 */
public interface PropertyListingService {

    /** History page used when none is given. */
    int DEFAULT_HISTORY_PAGE = 0;
    /** History page size used when none is given. */
    int DEFAULT_HISTORY_SIZE = 20;
    /** Largest history page size. */
    int MAX_HISTORY_SIZE = 100;

    /**
     * Returns the current listing of a property: the most recent listing of an authorized source linked to it with
     * status {@code MATCHED}. A record of a home that was never listed at the source is not a listing.
     *
     * @param propertyId property ID
     * @return {@code LISTED} with the current listing, or {@code NO_LISTING} when the property has none
     * @throws IllegalArgumentException if the ID is missing or not positive (400)
     * @throws com.geointelli.ai.property.service.exception.PropertyNotFoundException if the property does not exist
     *         (404)
     * @throws org.springframework.web.server.ResponseStatusException 503 when the listing tables (V66, V70, V72) are
     *         not installed on this database
     */
    default PropertyListingsDTO getListings(Long propertyId) {
        return getListings(propertyId, null, null);
    }

    /**
     * Returns the current listing of a property and one page of the asking-price and status history of its linked
     * listings, newest first (SCRUM-122). The history holds asking prices only, never a completed-sale price.
     *
     * @param propertyId  property ID
     * @param historyPage history page, from 0; {@value #DEFAULT_HISTORY_PAGE} when null
     * @param historySize entries per history page, 1 to {@value #MAX_HISTORY_SIZE}; {@value #DEFAULT_HISTORY_SIZE}
     *                    when null
     * @return {@code LISTED} with the current listing and the history page, or {@code NO_LISTING} with an empty
     *         history
     * @throws IllegalArgumentException if the ID is missing or not positive, or the page or size is out of range (400)
     * @throws com.geointelli.ai.property.service.exception.PropertyNotFoundException if the property does not exist
     *         (404)
     * @throws org.springframework.web.server.ResponseStatusException 503 when the listing tables (V66, V70, V72) are
     *         not installed on this database
     */
    PropertyListingsDTO getListings(Long propertyId, Integer historyPage, Integer historySize);
}
