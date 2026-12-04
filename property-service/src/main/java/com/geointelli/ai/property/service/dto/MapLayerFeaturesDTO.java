package com.geointelli.ai.property.service.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Bounded features of a map layer.
 *
 * @param layerId   layer identifier
 * @param limit     maximum number of features returned per request
 * @param count     number of features returned
 * @param truncated {@code true} if more features exist in the area than {@code limit}
 * @param features  the features intersecting the bounding box
 * @param coverage  boundary layers: the loaded states the bounding box reaches; empty when the box is outside every
 *                  loaded state. Left out of the JSON for parcels
 * @param message   boundary layers: why the list is empty when the box has no coverage; otherwise left out
 */
public record MapLayerFeaturesDTO(
        String layerId,
        int limit,
        int count,
        boolean truncated,
        List<MapFeatureDTO> features,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        List<String> coverage,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String message) {

    /** Features of a layer without coverage information (parcels). */
    public MapLayerFeaturesDTO(String layerId, int limit, int count, boolean truncated, List<MapFeatureDTO> features) {
        this(layerId, limit, count, truncated, features, null, null);
    }
}
