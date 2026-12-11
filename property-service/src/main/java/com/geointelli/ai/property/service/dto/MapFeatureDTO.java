package com.geointelli.ai.property.service.dto;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Geographic feature of a map layer.
 *
 * @param id         feature identifier (parcel ID, or the row ID of a boundary layer)
 * @param folio      parcel folio number; {@code null} for boundary layers
 * @param geometry   feature geometry (type and coordinates, WGS84)
 * @param properties labels and metadata of a boundary layer feature (name, jurisdiction, source, vintage);
 *                   left out of the JSON for parcels
 */
public record MapFeatureDTO(
        Long id,
        String folio,
        GeometryDTO geometry,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Map<String, Object> properties
) {

    /** A parcel feature, which carries no properties. */
    public MapFeatureDTO(Long id, String folio, GeometryDTO geometry) {
        this(id, folio, geometry, null);
    }
}
