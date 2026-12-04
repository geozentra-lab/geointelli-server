package com.geointelli.ai.property.service.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.geointelli.ai.property.service.dto.GeometryDTO;
import com.geointelli.ai.property.service.enums.MapLayer;

/**
 * Read access to the boundary map layers of SCRUM-209, loaded by the reference-data import: {@code cities}
 * ({@code place_boundaries}, migration V61: Census places), {@code zips} ({@code zcta_boundaries}, migration V62:
 * Census ZIP Code Tabulation Areas) and {@code neighborhoods} ({@code neighborhood_boundaries}, migration V63:
 * official city neighborhoods). Coverage is counted in areas: states for cities and zips (e.g. {@code FL}), cities
 * for neighborhoods (e.g. {@code City of Miami, FL}), because a neighborhood source covers one city only. The tables are not JPA entities, so the implementation uses native SQL.
 * Every method is a read.
 */
public interface BoundaryLayerReader {

    /**
     * One feature of a boundary layer.
     *
     * @param id         row ID, kept when the source is imported again
     * @param properties labels and metadata of the feature, in display order (see the implementation per layer)
     * @param geometry   boundary as a GeoJSON MultiPolygon in WGS 84, coordinates with 5 decimals
     */
    record BoundaryRow(long id, Map<String, Object> properties, GeometryDTO geometry) {}

    /**
     * What a layer holds: the areas loaded, the number of features and the time of the last load.
     *
     * @param coverage     the loaded areas, sorted: state codes (cities, zips) or cities such as
     *                     {@code City of Miami, FL} (neighborhoods); empty when nothing is loaded
     * @param featureCount number of features
     * @param lastLoaded   time of the most recent load; null when nothing is loaded
     */
    record LayerSummary(List<String> coverage, long featureCount, LocalDateTime lastLoaded) {}

    /**
     * Features of a boundary layer intersecting a bounding box, the largest land area first.
     *
     * @param layer            {@link MapLayer#CITIES}, {@link MapLayer#ZIPS} or {@link MapLayer#NEIGHBORHOODS}
     * @param minLng           west edge (WGS 84)
     * @param minLat           south edge
     * @param maxLng           east edge
     * @param maxLat           north edge
     * @param stateCode        only features of this state (a ZCTA's primary state); null for every state
     * @param countyFips5      only features lying in this county; null for every county
     * @param incorporated     cities only: true for municipalities, false for CDPs, null for both; ignored for zips
     * @param toleranceDegrees simplification of the returned outlines in degrees; 0 returns them exactly
     * @param limit            maximum number of rows
     * @return the features, at most {@code limit}
     * @throws IllegalArgumentException if the layer is not a boundary layer
     */
    List<BoundaryRow> findWithinBoundingBox(MapLayer layer, double minLng, double minLat, double maxLng, double maxLat,
                                            String stateCode, String countyFips5, Boolean incorporated,
                                            double toleranceDegrees, int limit);

    /**
     * Loaded areas of a layer that the bounding box reaches: states whose features' extent meets the box (cities,
     * zips), or cities with at least one neighborhood in the box (neighborhoods, so a box next to a covered city but
     * outside it is not reported as covered).
     *
     * @return the areas, sorted, labelled as in {@link LayerSummary#coverage()}; empty when the box has no coverage
     */
    List<String> coverageIn(MapLayer layer, double minLng, double minLat, double maxLng, double maxLat);

    /** What a boundary layer holds; an empty summary when nothing is loaded. */
    LayerSummary summary(MapLayer layer);

    /**
     * Whether the table of a boundary layer exists, i.e. its migration (V61, V62 or V63) is applied. The other
     * methods of a layer query its table, so they are called only when this is true.
     *
     * @throws IllegalArgumentException if the layer is not a boundary layer
     */
    boolean hasTable(MapLayer layer);

    /**
     * The two-letter code of a state given by code or name, any case.
     *
     * @return the code from the {@code states} table; empty when the state is unknown
     */
    Optional<String> stateCode(String state);

    /**
     * The state of a county given by its five-digit FIPS code ({@code counties.fips_code}).
     *
     * @return the two-letter code of the county's state; empty when no county has that code
     */
    Optional<String> stateOfCounty(String countyFips5);
}
