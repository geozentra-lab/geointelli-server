package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.PageResponse;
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

import java.util.List;

/**
 * Builds the listing response of a property from the stored listings and their history. The property is checked
 * first, so an unknown property (404) is never mistaken for a property without a listing ({@code NO_LISTING}).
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
    public PropertyListingsDTO getListings(Long propertyId, Integer historyPage, Integer historySize) {
        if (propertyId == null || propertyId <= 0) {
            throw new IllegalArgumentException("id must be positive, got " + propertyId);
        }
        int page = historyPage == null ? DEFAULT_HISTORY_PAGE : historyPage;
        int size = historySize == null ? DEFAULT_HISTORY_SIZE : historySize;
        if (page < 0) {
            throw new IllegalArgumentException("historyPage must be 0 or greater, got " + page);
        }
        if (size < 1 || size > MAX_HISTORY_SIZE) {
            throw new IllegalArgumentException("historySize must be between 1 and " + MAX_HISTORY_SIZE + ", got "
                    + size);
        }
        if (!propertyRepository.existsById(propertyId)) {
            throw new PropertyNotFoundException("Property not found: " + propertyId);
        }
        requireListingTables();
        return listingRepository.findCurrent(propertyId)
                .map(current -> PropertyListingsDTO.listed(propertyId, current, history(propertyId, page, size)))
                .orElseGet(() -> PropertyListingsDTO.noListing(propertyId, page(List.of(), page, size, 0)));
    }

    /** One page of the property's history; a page past the last entry is empty, with the true totals. */
    private PageResponse<PropertyListingsDTO.HistoryEntry> history(long propertyId, int page, int size) {
        long total = listingRepository.countHistory(propertyId);
        long offset = (long) page * size;
        List<PropertyListingsDTO.HistoryEntry> entries = offset >= total ? List.of()
                : listingRepository.findHistory(propertyId, offset, size);
        return page(entries, page, size, total);
    }

    private static PageResponse<PropertyListingsDTO.HistoryEntry> page(List<PropertyListingsDTO.HistoryEntry> entries,
                                                                      int page, int size, long total) {
        long totalPages = (total + size - 1) / size;
        return new PageResponse<>(entries, page, size, total, totalPages, page == 0, page >= totalPages - 1);
    }

    /**
     * 503 when V66 (listings), V70 (listing_property_matches) or V72 (listing_observations) has not been applied:
     * without them the listing or its history cannot be read, and answering {@code NO_LISTING} or an empty history
     * would claim the property has none.
     */
    private void requireListingTables() {
        String missing = !scopes.hasTable(PropertyListingJdbcRepository.LISTINGS_TABLE) ? "V66 (listings)"
                : !scopes.hasTable(PropertyListingJdbcRepository.MATCHES_TABLE) ? "V70 (listing_property_matches)"
                : !scopes.hasTable(PropertyListingJdbcRepository.OBSERVATIONS_TABLE) ? "V72 (listing_observations)"
                : null;
        if (missing != null) {
            log.warn("Property listings requested but migration {} is not applied", missing);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, LISTINGS_UNAVAILABLE);
        }
    }
}
