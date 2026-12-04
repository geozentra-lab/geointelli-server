package com.geointelli.ai.property.service.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.Optional;

/**
 * Static catalog of the map layers supported by the platform.
 * <p>
 * Only layers backed by verified geometry data are listed here.
 * Layer IDs are shared by all map-layer endpoints.
 */
@Getter
@RequiredArgsConstructor
public enum MapLayer {
    PARCELS("parcels", "Property parcels", "polygon", "Geozentra Parcel Data"),
    /**
     * Census places (SCRUM-209): cities, towns, villages, and census designated places (CDPs, which are not
     * municipalities). Listed only when places are loaded.
     */
    CITIES("cities", "Cities, towns, villages and census designated places", "polygon",
            "US Census Bureau cartographic boundary files, Places, 1:500,000"),
    /**
     * ZIP code areas (SCRUM-209): Census ZIP Code Tabulation Areas, which approximate USPS ZIP codes (USPS publishes
     * no ZIP boundaries). Listed only when ZCTAs are loaded.
     */
    ZIPS("zips", "ZIP code areas (Census ZCTA)", "polygon",
            "US Census Bureau cartographic boundary files, ZIP Code Tabulation Areas 2020, 1:500,000"),
    /**
     * Official city neighborhoods (SCRUM-209), as each city publishes them; coverage is the loaded cities only
     * (first: City of Miami, City of Orlando). Listed only when neighborhoods are loaded.
     */
    NEIGHBORHOODS("neighborhoods", "Neighborhoods (official city boundaries)", "polygon",
            "City GIS neighborhood layers: City of Miami, City of Orlando");

    /** The boundary layers of SCRUM-209, read from reference tables and listed only when loaded. */
    public static final List<MapLayer> BOUNDARY_LAYERS = List.of(CITIES, ZIPS, NEIGHBORHOODS);

    private final String id;
    private final String name;
    private final String type;
    private final String source;

    /** Returns the layer with the given ID, or empty if it is not supported. */
    public static Optional<MapLayer> fromId(String id) {
        for (MapLayer layer : values()) {
            if (layer.id.equals(id)) {
                return Optional.of(layer);
            }
        }
        return Optional.empty();
    }
}

