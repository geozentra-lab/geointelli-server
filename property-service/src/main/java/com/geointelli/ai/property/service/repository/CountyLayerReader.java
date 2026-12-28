package com.geointelli.ai.property.service.repository;

import java.util.List;

import com.geointelli.ai.property.service.enums.MapLayer;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.BoundaryRow;
import com.geointelli.ai.property.service.repository.BoundaryLayerReader.LayerSummary;

/**
 * What the map layers loaded per county have in common: the hazard and school layers ({@link ReferenceLayerReader},
 * SCRUM-216) and the map overlays ({@link MapOverlayLayerReader}, SCRUM-218). They are filtered by county only, and
 * their coverage is counted in counties labelled {@code Miami-Dade, FL}. Every method is a read.
 */
public interface CountyLayerReader {

    /**
     * Features of the layer intersecting a bounding box, in the layer's own order.
     *
     * @param countyFips5      only features of this county; null for every county
     * @param toleranceDegrees simplification of returned polygons and lines in degrees; 0 returns them exactly
     * @param limit            maximum number of rows
     */
    List<BoundaryRow> findWithinBoundingBox(MapLayer layer, double minLng, double minLat, double maxLng, double maxLat,
                                            String countyFips5, double toleranceDegrees, int limit);

    /** Loaded counties of the layer that the bounding box reaches, sorted; empty when the box has no coverage. */
    List<String> coverageIn(MapLayer layer, double minLng, double minLat, double maxLng, double maxLat);

    /** The loaded counties, the number of features and the time of the last load. */
    LayerSummary summary(MapLayer layer);

    /** Whether the tables of the layer exist (its migration is applied); the other methods need them. */
    boolean hasTable(MapLayer layer);
}
