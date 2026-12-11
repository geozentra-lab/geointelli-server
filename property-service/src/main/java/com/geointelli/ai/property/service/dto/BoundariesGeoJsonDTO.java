package com.geointelli.ai.property.service.dto;

/**
 * State or county boundaries (SCRUM-208) as sent by {@code GET /api/locations/states/boundaries} and
 * {@code GET /api/locations/counties/boundaries}: a ready-made GeoJSON FeatureCollection and its ETag, a
 * fingerprint of that exact text that browsers send back to ask whether it changed.
 *
 * @param geoJson the FeatureCollection, one feature per state or county
 * @param etag the strong ETag of {@code geoJson}, quoted as HTTP requires
 */
public record BoundariesGeoJsonDTO(String geoJson, String etag) {
}
