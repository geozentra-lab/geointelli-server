package com.geointelli.ai.property.service.repository;

import java.util.List;

import com.geointelli.ai.property.service.enums.MapLayer;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.BoundaryRow;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.LayerSummary;

/**
 * Read access to the hazard and school map layers of SCRUM-216, drawn from reference data loaded for location
 * intelligence: {@code flood-zones} ({@code flood_zones}, migration V42: FEMA flood hazard zones), {@code hazard-risk}
 * ({@code census_tracts} with {@code nri_tract_risk}, migration V42: the FEMA National Risk Index per census tract)
 * and {@code schools} ({@code schools} with {@code school_grades}, migration V44). These data are loaded per county, so
 * coverage is counted in counties, labelled {@code Miami-Dade, FL} (the five-digit FIPS code when the county is not
 * in {@code counties}). Features and summaries use the records of {@link BoundaryLayerReader}. The tables are not JPA
 * entities, so the implementation uses native SQL. Every method is a read.
 */
public interface ReferenceLayerReader extends CountyLayerReader {

    /**
     * Features of a hazard or school layer intersecting a bounding box. Flood zones come with the high-risk zones
     * (Special Flood Hazard Area) first, then the largest; census tracts the largest land area first; schools the
     * largest enrollment first. Only open schools and stored flood zone outlines are returned.
     *
     * @param layer            {@link MapLayer#FLOOD_ZONES}, {@link MapLayer#HAZARD_RISK} or {@link MapLayer#SCHOOLS}
     * @param minLng           west edge (WGS 84)
     * @param minLat           south edge
     * @param maxLng           east edge
     * @param maxLat           north edge
     * @param countyFips5      only features of this county; null for every county
     * @param toleranceDegrees simplification of the returned polygons in degrees; 0 returns them exactly; ignored for
     *                         the school points
     * @param limit            maximum number of rows
     * @return the features, at most {@code limit}; a polygon is a GeoJSON MultiPolygon, a school a Point, in WGS 84
     *         with 5 decimals
     * @throws IllegalArgumentException if the layer is not a hazard or school layer
     */
    List<BoundaryRow> findWithinBoundingBox(MapLayer layer, double minLng, double minLat, double maxLng, double maxLat,
                                            String countyFips5, double toleranceDegrees, int limit);

    /**
     * Loaded counties of a layer that the bounding box reaches: the counties listed by {@link #summary(MapLayer)}
     * whose outline ({@code counties.boundary}) meets the box; a county without outline is reached when one of its
     * features' bounding box meets the box.
     *
     * @return the counties, sorted, labelled as in {@link #summary(MapLayer)}; empty when the box has no coverage
     */
    List<String> coverageIn(MapLayer layer, double minLng, double minLat, double maxLng, double maxLat);

    /**
     * What a layer holds: the loaded counties, the number of features and the time of the last load. Flood zones
     * count the stored parts with an outline (a FEMA polygon is stored cut into parts, each served as a feature) and
     * take their load time from the import log; hazard risk counts the tracts that have a National Risk Index row,
     * so the layer is empty until the index is loaded; schools count the open ones.
     */
    LayerSummary summary(MapLayer layer);

    /**
     * Whether the tables of a layer exist, i.e. its migration (V42 or V44) is applied. The other methods of a layer
     * query its tables, so they are called only when this is true.
     *
     * @throws IllegalArgumentException if the layer is not a hazard or school layer
     */
    boolean hasTable(MapLayer layer);
}
