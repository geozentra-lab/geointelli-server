package com.geointelli.ai.property.service.repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.geointelli.ai.property.service.enums.Amenity;

/**
 * Database access of the amenity index the property search filters by (migration V78): {@code property_amenities},
 * the amenities each property has, and {@code county_amenity_coverage}, how many properties of each county show each
 * amenity. Both are filled from {@code extra_features} by {@link #rebuild()}.
 */
public interface AmenityIndexReader {

    /**
     * How much a county publishes an amenity.
     *
     * @param countyId               the county
     * @param amenity                the amenity
     * @param propertiesShowing      properties of the county having the amenity
     * @param propertiesWithFeatures properties of the county with at least one described extra feature
     */
    record CountyCoverage(long countyId, Amenity amenity, long propertiesShowing, long propertiesWithFeatures) {}

    /** Whether both tables of migration V78 exist. */
    boolean tablesExist();

    /**
     * Replaces every row of both tables with what the extra features show now: only the features of each property's
     * latest roll year (all of them when none has a roll year), by the rules of {@link Amenity}. Must run in a
     * transaction: searches keep the previous rows until it commits.
     *
     * @return properties written per amenity; empty when another rebuild is running, which this one leaves to finish
     */
    Optional<Map<Amenity, Integer>> rebuild();

    /** Every row of {@code county_amenity_coverage}; empty before the first rebuild. */
    List<CountyCoverage> coverage();
}
