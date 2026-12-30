package com.geointelli.ai.property.service.repository;

import java.util.Map;
import java.util.Set;

import com.geointelli.ai.property.service.enums.Amenity;

/**
 * Reads which counties publish each amenity of the property search (SCRUM-124): a county publishes an amenity when the
 * extra features of at least one of its properties show it ({@link Amenity#shownBy}).
 */
public interface AmenityCoverageReader {

    /**
     * The publishing counties of every amenity, read in one pass over {@code extra_features} (minutes on RDS).
     * Properties without a county and features without a description are ignored.
     *
     * @return one entry per amenity, with the IDs of its publishing counties (empty when none publishes it)
     */
    Map<Amenity, Set<Long>> countiesPublishingEachAmenity();
}
