package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.PropertyListingsDTO;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;
import com.geointelli.ai.property.service.repository.PropertyListingJdbcRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.service.PropertyListingService;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Builds the listing response of a property from the stored listings. The property is checked first, so an unknown
 * property (404) is never mistaken for a property without a listing ({@code NO_LISTING}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PropertyListingServiceImpl implements PropertyListingService {

    static final String LISTINGS_UNAVAILABLE = "Listing data is not available on this server yet";

    private final PropertyRepository propertyRepository;
    private final PropertyListingJdbcRepository listingRepository;
    private final ReferenceDataScopeService scopes;

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public PropertyListingsDTO getListings(Long propertyId) {
        if (propertyId == null || propertyId <= 0) {
            throw new IllegalArgumentException("id must be positive, got " + propertyId);
        }
        if (!propertyRepository.existsById(propertyId)) {
            throw new PropertyNotFoundException("Property not found: " + propertyId);
        }
        requireListingTables();
        return listingRepository.findCurrent(propertyId)
                .map(current -> PropertyListingsDTO.listed(propertyId, current))
                .orElseGet(() -> PropertyListingsDTO.noListing(propertyId));
    }

    /**
     * 503 when V66 (listings) or V70 (listing_property_matches) has not been applied: without them no listing can be
     * read, and answering {@code NO_LISTING} would claim the property has none.
     */
    private void requireListingTables() {
        String missing = !scopes.hasTable(PropertyListingJdbcRepository.LISTINGS_TABLE) ? "V66 (listings)"
                : !scopes.hasTable(PropertyListingJdbcRepository.MATCHES_TABLE) ? "V70 (listing_property_matches)"
                : null;
        if (missing != null) {
            log.warn("Property listings requested but migration {} is not applied", missing);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, LISTINGS_UNAVAILABLE);
        }
    }
}
