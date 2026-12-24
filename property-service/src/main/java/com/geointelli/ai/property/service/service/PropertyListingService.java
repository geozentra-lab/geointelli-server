package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.PropertyListingsDTO;

/**
 * Reads the listing of a property (SCRUM-121, story SCRUM-51) from the stored listings (SCRUM-119) linked to it by
 * SCRUM-120. No listing provider is contacted.
 */
public interface PropertyListingService {

    /**
     * Returns the current listing of a property: the most recent listing of an authorized source linked to it with
     * status {@code MATCHED}. A record of a home that was never listed at the source is not a listing.
     *
     * @param propertyId property ID
     * @return {@code LISTED} with the current listing, or {@code NO_LISTING} when the property has none
     * @throws IllegalArgumentException if the ID is missing or not positive (400)
     * @throws com.geointelli.ai.property.service.exception.PropertyNotFoundException if the property does not exist
     *         (404)
     * @throws org.springframework.web.server.ResponseStatusException 503 when the listing tables (V66, V70) are not
     *         installed on this database
     */
    PropertyListingsDTO getListings(Long propertyId);
}
