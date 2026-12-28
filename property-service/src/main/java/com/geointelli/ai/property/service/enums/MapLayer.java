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
            "City GIS neighborhood layers: City of Miami, City of Orlando"),
    /**
     * FEMA flood hazard zones (SCRUM-216), as stored by the environmental reference data (V42): one feature per part
     * of a FEMA zone polygon. Listed only when flood zones are loaded.
     */
    FLOOD_ZONES("flood-zones", "Flood hazard zones (FEMA)", "polygon",
            "FEMA National Flood Hazard Layer (NFHL), flood hazard zones"),
    /**
     * Natural hazard risk per census tract (SCRUM-216): the FEMA National Risk Index scores and ratings (overall,
     * wildfire, coastal flooding, riverine flooding, hurricane) on the tract outlines. Listed only when the index is
     * loaded.
     */
    HAZARD_RISK("hazard-risk", "Natural hazard risk by census tract (wildfire, flooding, hurricane)", "polygon",
            "FEMA National Risk Index; US Census Bureau TIGER/Line census tracts"),
    /**
     * Open public and charter schools as points (SCRUM-216), with their newest Florida school grade. Listed only when
     * schools are loaded.
     */
    SCHOOLS("schools", "Public and charter schools with their state school grade", "point",
            "School district GIS and NCES Common Core of Data; FLDOE school grades"),
    /**
     * Crime (SCRUM-218) on two levels: every county with its crime score ({@code county_crime_scores}, V54), and on
     * top the cities whose police report to the FBI with their incidents per 1,000 residents ({@code place_crime_rates},
     * V76). Each feature names its level, source and year. Listed only when one of them is loaded.
     */
    CRIME("crime", "Crime: county score, and incidents per 1,000 residents in cities reporting to the FBI", "polygon",
            "FDLE county crime rates (county score); FBI Crime Data Explorer NIBRS, city police agencies"),
    /**
     * New housing authorized by building permits in the newest 12 months loaded (SCRUM-218), per county and per city
     * ({@code building_permit_counts}, V76). Listed only when loaded.
     */
    BUILDING_PERMITS("building-permits", "New homes authorized by building permits (newest 12 months), by county and city",
            "polygon", "US Census Bureau Building Permits Survey"),
    /**
     * New-construction building permits as points on their parcel (SCRUM-218, {@code development_permits}, V76; first:
     * Miami-Dade County). Listed only when loaded.
     */
    DEVELOPMENT_PERMITS("development-permits", "New construction permits (homes, commercial and public buildings)",
            "point", "Miami-Dade County building permits (Open Data Hub)"),
    /** Active transit stops and stations (SCRUM-218, {@code transit_stops}, V76). Listed only when loaded. */
    TRANSIT_STOPS("transit-stops", "Transit stops and stations (bus, Metrorail, Metromover)", "point",
            "Miami-Dade Department of Transportation and Public Works (DTPW)"),
    /** Transit routes and rail lines (SCRUM-218, {@code transit_routes}, V76). Listed only when loaded. */
    TRANSIT_ROUTES("transit-routes", "Transit routes and rail lines (bus, Metrorail, Metromover, Tri-Rail)", "line",
            "Miami-Dade Department of Transportation and Public Works (DTPW)");

    /** The boundary layers of SCRUM-209, read from reference tables and listed only when loaded. */
    public static final List<MapLayer> BOUNDARY_LAYERS = List.of(CITIES, ZIPS, NEIGHBORHOODS);

    /**
     * The hazard and school layers of SCRUM-216, read from the environmental (V42) and school (V44) reference tables,
     * filtered by county only and listed only when loaded.
     */
    public static final List<MapLayer> REFERENCE_LAYERS = List.of(FLOOD_ZONES, HAZARD_RISK, SCHOOLS);

    /**
     * The map overlays of SCRUM-218 (crime, permits, transit), read from the V76 tables (and the county crime scores
     * of V54), filtered by county only like {@link #REFERENCE_LAYERS} and listed only when loaded.
     */
    public static final List<MapLayer> OVERLAY_LAYERS = List.of(CRIME, BUILDING_PERMITS, DEVELOPMENT_PERMITS,
            TRANSIT_STOPS, TRANSIT_ROUTES);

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

