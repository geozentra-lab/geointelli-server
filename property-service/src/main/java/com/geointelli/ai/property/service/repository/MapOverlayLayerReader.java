package com.geointelli.ai.property.service.repository;

/**
 * Read access to the map overlays of SCRUM-218: {@code crime} ({@code county_crime_scores}, V54, and
 * {@code place_crime_rates}, V76), {@code building-permits} ({@code building_permit_counts}), {@code development-permits}
 * ({@code development_permits}), {@code transit-stops} ({@code transit_stops}) and {@code transit-routes}
 * ({@code transit_routes}). Filtered by county and labelled like the hazard and school layers; see
 * {@link CountyLayerReader}.
 */
public interface MapOverlayLayerReader extends CountyLayerReader {
}
