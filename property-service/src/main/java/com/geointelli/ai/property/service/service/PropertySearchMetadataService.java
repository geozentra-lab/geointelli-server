package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.PropertySearchMetadataDTO;

/**
 * Catalogue of the options the property search accepts (SCRUM-262), for the Explore filter and sort controls.
 */
public interface PropertySearchMetadataService {

    /**
     * The filters, ranges, sort options and paging of {@code GET /api/properties/search}. The answer is the same for
     * every caller and is built from the search's own rules: no property, listing or other data is read.
     *
     * @return the catalogue, always in the same order
     */
    PropertySearchMetadataDTO metadata();
}
