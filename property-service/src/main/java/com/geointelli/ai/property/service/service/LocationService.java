package com.geointelli.ai.property.service.service;

import java.time.Duration;
import java.util.List;
import com.geointelli.ai.property.service.dto.CountyLocationDTO;
import com.geointelli.ai.property.service.dto.BoundariesGeoJsonDTO;
import com.geointelli.ai.property.service.dto.StateDTO;

/** Provides valid geography options for preference selection. */
public interface LocationService {
    /** How long the state boundaries are kept in memory before they are read again. */
    Duration BOUNDARIES_CACHE = Duration.ofHours(1);

    /**
     * Display simplification of the state boundaries, in degrees (about 2 km), invisible on a map of the whole
     * country; keeps the 50 states and DC near 350 KB. The database keeps the full 1:500,000 outlines.
     */
    double BOUNDARIES_TOLERANCE_DEGREES = 0.02;

    /**
     * Display simplification of the county boundaries, in degrees (about 50 m), invisible on a map of one county;
     * keeps one state's counties near 365 KB for Florida. The database keeps the full 1:500,000 outlines.
     */
    double COUNTY_BOUNDARIES_TOLERANCE_DEGREES = 0.0005;

    /** Returns states currently registered in the database. */
    List<StateDTO> getStates();
    /** Returns registered counties belonging to the selected state. */
    List<CountyLocationDTO> getCounties(Long stateId);

    /**
     * Returns every state that has a boundary as a GeoJSON FeatureCollection (SCRUM-208): per state its code,
     * name, FIPS code, boundary source and vintage, and hasData (at least one property). Geometries are
     * simplified for display. The result is kept in memory for {@code BOUNDARIES_CACHE} because boundaries change
     * only with a new migration and hasData only when a new state is imported.
     *
     * @return the FeatureCollection and its ETag; an empty FeatureCollection when no state has a boundary
     */
    BoundariesGeoJsonDTO getStateBoundaries();

    /**
     * Returns the counties of one state that have a boundary, as a GeoJSON FeatureCollection (SCRUM-208): per
     * county its id, name, FIPS code, state code, boundary source and vintage, and hasData (at least one
     * property). Geometries are simplified for display ({@code COUNTY_BOUNDARIES_TOLERANCE_DEGREES}). Kept in memory
     * per state for {@code BOUNDARIES_CACHE} like the state boundaries: reading one state takes about 1.5 s on half a
     * million properties (finding which counties hold properties reads the properties table once), and all states
     * together hold about 14 MB.
     *
     * @param state two-letter state code or state name, any case
     * @return the FeatureCollection and its ETag; an empty FeatureCollection when the state has no county boundary
     * @throws IllegalArgumentException (answered 400) when the state is blank or unknown
     */
    BoundariesGeoJsonDTO getCountyBoundaries(String state);

    /**
     * Resolves the {@code state} filter of the Explore endpoints (SCRUM-208): a two-letter state code, any case,
     * for example {@code FL} or {@code fl}. The full state name ({@code Florida}) is also accepted, because the
     * property search accepted it before this filter existed.
     *
     * @param state the filter value; must not be blank
     * @return the state
     * @throws IllegalArgumentException (answered 400) when no state has this code or name
     */
    StateDTO requireState(String state);
}
