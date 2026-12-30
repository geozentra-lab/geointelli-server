package com.geointelli.ai.property.service.service;

import java.util.Optional;
import java.util.Set;

import com.geointelli.ai.property.service.enums.Amenity;

/**
 * Which counties publish each amenity of the property search (SCRUM-124). A county publishes an amenity when the
 * extra features of at least one of its properties show it ({@link Amenity#shownBy}). Only there does a property
 * without the amenity count as "without": elsewhere nothing is known, so an amenity filter set to false leaves the
 * county's properties out.
 */
public interface AmenityCoverageService {

    /**
     * IDs of the counties that publish the amenity.
     *
     * <p>The answer is computed for every county and amenity in one pass over {@code extra_features}, which takes
     * minutes on RDS, so it is kept for a day. The first call starts that pass in the background and returns empty;
     * later calls return the last answer, and start a new pass once it is older than a day.
     *
     * @param amenity the amenity
     * @return the counties, or empty while the first pass runs (or after it failed: the next call starts a new one)
     */
    Optional<Set<Long>> countiesPublishing(Amenity amenity);
}
