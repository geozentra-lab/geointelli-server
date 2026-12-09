package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.MapLayerDTO;
import com.geointelli.ai.property.service.dto.MapLayerFeaturesDTO;

import java.util.List;

public interface MapLayerService {

    /**
     * Returns the map layers that are supported by the platform.
     * <p>
     * Only layers backed by verified geometry data are returned: a boundary layer
     * ({@code cities}, {@code zips}, {@code neighborhoods}) is listed only when its data is
     * loaded, with the loaded states (cities for neighborhoods) as its coverage; a hazard or
     * school layer of SCRUM-216 ({@code flood-zones}, {@code hazard-risk}, {@code schools}) only
     * when its data is loaded, with the loaded counties (e.g. {@code Miami-Dade, FL}) as its
     * coverage. Unsupported layers (e.g. price) are never listed. When a layer has no data,
     * its coverage is empty, its feature count is {@code 0} and its
     * last update time is {@code null}.
     *
     * @return the list of available map layers with their metadata
     */
    List<MapLayerDTO> getAvailableLayers();

    /**
     * Returns the features of a supported map layer that intersect a bounding box.
     * <p>
     * At most 500 features are returned; {@code truncated} is {@code true}
     * when more features exist in the area. An area without data returns
     * an empty feature list.
     * <p>
     * The five-argument method without the {@code county} and {@code incorporated} filters.
     *
     * @param layerId catalog layer identifier, e.g. {@code parcels}
     * @param bbox    bounding box as {@code minLng,minLat,maxLng,maxLat} (WGS84)
     * @param state   optional state filter: two-letter code or name, any case; for {@code parcels} (SCRUM-208) null
     *                or blank means every state, otherwise only features of properties in that state are returned
     * @return the bounded features of the layer
     * @throws com.geointelli.ai.property.service.exception.MapLayerNotFoundException
     *         if the layer is unknown or not supported
     * @throws IllegalArgumentException if the bounding box is malformed, out of range or not ordered, or the
     *         state is unknown
     */
    MapLayerFeaturesDTO getLayerFeatures(String layerId, String bbox, String state);

    /**
     * Returns the features of a supported map layer that intersect a bounding box, with the filters of the boundary
     * layers (SCRUM-209).
     * <p>
     * {@code cities} and {@code zips}: the Census places or ZIP Code Tabulation Areas of the loaded states, the
     * largest land area first, at most
     * {@value #BOUNDARY_FEATURE_LIMIT}; a city carries its GEOID, name, type, state, counties, source and vintage, a
     * ZIP its ZCTA code, primary state, counties, source and vintage; {@code neighborhoods}: the official
     * neighborhoods of the loaded cities, each with its source id and name as published, city, state, counties,
     * source and vintage, and coverage given per city ({@code City of Miami, FL}). Outlines are exact when the box spans at most {@value #EXACT_OUTLINE_MAX_SPAN_DEGREES} degrees; a wider
     * box (a whole county or state) gets outlines simplified in proportion to its span (span / 
     * {@value #SIMPLIFY_SPAN_DIVISOR} degrees), like the state boundaries. {@code coverage} lists the loaded states the box reaches; when it is empty the box is outside the
     * layer's data and {@code message} says so, so an empty list never reads as "no city here".
     * {@code flood-zones}, {@code hazard-risk} and {@code schools} (SCRUM-216): FEMA flood hazard zones (high-risk zones
     * first), census tracts with their FEMA National Risk Index scores and ratings, and open schools as points with
     * their newest FLDOE grade; at most {@value #BOUNDARY_FEATURE_LIMIT}, tract outlines simplified like the
     * boundary outlines. Flood zones are drawn only in a box of at most {@value #FLOOD_ZONES_MAX_SPAN_DEGREES} degrees
     * (a wider one returns no feature and a {@code message} asking to zoom in), always simplified by span /
     * {@value #SIMPLIFY_SPAN_DIVISOR}. They are loaded per county: only {@code county} filters them, {@code state}
     * and {@code incorporated} are refused, and {@code coverage} lists the loaded counties the box reaches (with the
     * same {@code message} when it is empty).
     * {@code parcels}: {@code state} (SCRUM-208) keeps the parcels of properties in that state, and a null or blank
     * state means every state; {@code county} and {@code incorporated} are not supported and must be omitted.
     *
     * @param layerId      catalog layer identifier, e.g. {@code cities}
     * @param bbox         bounding box as {@code minLng,minLat,maxLng,maxLat} (WGS84)
     * @param state        optional state code or name, e.g. {@code FL} or {@code Florida}; for {@code parcels}, the
     *                     state of the parcels' properties
     * @param county       optional five-digit county FIPS code, e.g. {@code 12086}
     * @param incorporated cities only, optional: {@code true} for municipalities only, {@code false} for CDPs only
     * @return the bounded features of the layer
     * @throws com.geointelli.ai.property.service.exception.MapLayerNotFoundException
     *         if the layer is unknown or not supported
     * @throws IllegalArgumentException if the bounding box or a filter is invalid, the state or county is unknown,
     *         the county is not in the state, or a filter is given for a layer that does not support it
     */
    MapLayerFeaturesDTO getLayerFeatures(String layerId, String bbox, String state, String county, Boolean incorporated);

    /** Maximum number of features of a boundary layer returned per request. */
    int BOUNDARY_FEATURE_LIMIT = 500;

    /** Widest box, in degrees of longitude or latitude, whose boundary features keep their exact outlines. */
    double EXACT_OUTLINE_MAX_SPAN_DEGREES = 0.5;

    /**
     * A wider box simplifies the outlines by its span divided by this: a state-wide box of 8 degrees gets 0.004 degrees
     * (about 400 m, less than one screen pixel at that zoom); a county-wide box of 1 degree gets 0.0005 (about 50 m).
     */
    double SIMPLIFY_SPAN_DIVISOR = 2000;

    /**
     * Widest box, in degrees of longitude or latitude, in which flood zones are drawn (SCRUM-216). FEMA zones are
     * stored cut into parts of at most 256 points (61,000 parts for Miami-Dade) and the high-risk-first order reads
     * every part of the box, so a wider box returns no feature and a message asking to zoom in (a 0.2 degree box of
     * Miami takes about half a second). In the box, flood zones are simplified by span / {@value #SIMPLIFY_SPAN_DIVISOR}
     * (about one screen pixel): exact, 500 parts weigh over 1 MB.
     */
    double FLOOD_ZONES_MAX_SPAN_DEGREES = 0.25;
}
