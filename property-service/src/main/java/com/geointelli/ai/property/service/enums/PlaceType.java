package com.geointelli.ai.property.service.enums;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Kinds of place the unified map search finds and the property search filters by (SCRUM-219). Each kind has one
 * stable identifier, the one the other map endpoints already take: the two-letter state code, the five-digit county
 * FIPS code (the heatmap and the area summary), the seven-digit Census place GEOID, the five-digit ZIP code (ZCTA)
 * and the neighborhood id of the {@code neighborhoods} map layer.
 */
public enum PlaceType {

    /** A state, by its two-letter code. */
    STATE("state", "states", null, "^[A-Za-z]{2}$", "a two-letter state code, e.g. FL"),
    /** A county or county equivalent (parish, borough, independent city), by its five-digit FIPS code. */
    COUNTY("county", "counties", null, "^[0-9]{5}$", "a five-digit county FIPS code, e.g. 12086"),
    /** A city, town, village or census designated place (Census place, migration V61), by its GEOID. */
    CITY("city", "cities", "place_boundaries", "^[0-9]{7}$", "a seven-digit Census place GEOID, e.g. 1245000"),
    /** A ZIP code area (Census ZCTA, migration V62), by its ZIP code. */
    ZIP("ZIP code area", "ZIP code areas", "zcta_boundaries", "^[0-9]{5}$", "a five-digit ZIP code, e.g. 33139"),
    /** An official city neighborhood (migration V63), by its id. */
    NEIGHBORHOOD("neighborhood", "neighborhoods", "neighborhood_boundaries", "^[1-9][0-9]{0,17}$",
            "a neighborhood id, e.g. 33");

    private final String label;
    private final String plural;
    private final String outlineTable;
    private final Pattern idPattern;
    private final String idFormat;

    PlaceType(String label, String plural, String outlineTable, String idPattern, String idFormat) {
        this.label = label;
        this.plural = plural;
        this.outlineTable = outlineTable;
        this.idPattern = Pattern.compile(idPattern);
        this.idFormat = idFormat;
    }

    /** Lower-case name for messages, e.g. {@code ZIP code area}. */
    public String label() {
        return label;
    }

    /** Plural for messages, e.g. {@code cities}. */
    public String plural() {
        return plural;
    }

    /** Format of this type's {@code placeId}, for messages and the search catalogue, e.g. {@code a five-digit ZIP code, e.g. 33139}. */
    public String idFormat() {
        return idFormat;
    }

    /**
     * Table holding the outline the property search filters by; null for states and counties, which are matched by
     * the property's county.
     */
    public String outlineTable() {
        return outlineTable;
    }

    /**
     * The place type named by a request parameter, any case.
     *
     * @throws IllegalArgumentException (answered 400) when it is blank or not a place type
     */
    public static PlaceType parse(String value) {
        if (value != null && !value.isBlank()) {
            String name = value.trim().toUpperCase(Locale.ROOT);
            for (PlaceType type : values()) {
                if (type.name().equals(name)) return type;
            }
        }
        throw new IllegalArgumentException("placeType must be STATE, COUNTY, CITY, ZIP or NEIGHBORHOOD");
    }

    /**
     * The place identifier in its stored form (a state code in upper case, the others as given).
     *
     * @throws IllegalArgumentException (answered 400) when it does not have this type's format
     */
    public String normalizeId(String id) {
        String value = id == null ? "" : id.trim();
        if (!idPattern.matcher(value).matches()) {
            throw new IllegalArgumentException("placeId of a " + name() + " must be " + idFormat);
        }
        return this == STATE ? value.toUpperCase(Locale.ROOT) : value;
    }
}
