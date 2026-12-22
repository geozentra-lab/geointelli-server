package com.geointelli.ai.property.service.repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.locationtech.jts.geom.Geometry;

import com.geointelli.ai.property.service.enums.PlaceType;

/**
 * Database access of the unified map search (SCRUM-219): the place-name index {@code place_search_index} (migration
 * V64), the addresses of our properties, and the outlines the property search filters by. The index is rebuilt from
 * the states and counties (V56 to V59) and the boundary tables of V61 to V63; a boundary table that does not exist yet
 * is skipped, so its place type is simply absent.
 */
public interface PlaceSearchReader {

    /** The place-name index (migration V64). */
    String INDEX_TABLE = "place_search_index";

    /**
     * One place of the index matching the typed text.
     *
     * @param type      kind of place
     * @param id        its stable identifier (state code, county FIPS, place GEOID, ZIP code or neighborhood id)
     * @param name      its name, e.g. {@code Orange}
     * @param label     what the dropdown shows, with the state, e.g. {@code Orange County, FL}
     * @param stateCode two-letter code of its state
     * @param counties  five-digit FIPS codes of the counties it lies in; empty for a state
     * @param minLng    west edge of its bounding box; null when it has no outline (as the other edges)
     * @param minLat    south edge
     * @param maxLng    east edge
     * @param maxLat    north edge
     * @param hasData   at least one of our properties lies in it
     */
    record PlaceMatch(PlaceType type, String id, String name, String label, String stateCode, List<String> counties,
                      Double minLng, Double minLat, Double maxLng, Double maxLat, boolean hasData) {}

    /**
     * One of our properties whose address matches the typed text.
     *
     * @param propertyId the property
     * @param label      its address as stored, without an empty ZIP+4 suffix ({@code -0000})
     */
    record AddressMatch(long propertyId, String label) {}

    /** Whether the table exists on the search path (its migration is applied). */
    boolean hasTable(String table);

    /** The typed text in the index's search form ({@code place_search_text}, migration V64). */
    String searchText(String query);

    /**
     * Places whose name starts with the text, have a word starting with it, or (when {@code fuzzy}) resemble it.
     * Order: {@code exactFirst} places named exactly so first; then name prefix before word prefix before resemblance;
     * then places with properties, places in a state with properties, exact names, closer resemblance, larger area.
     *
     * @param searchText  text in search form, from {@link #searchText}; only letters, digits and single spaces
     * @param fuzzy       also return names that only resemble the text (typos)
     * @param exactFirst  kind of place put first when its name or code equals the text; null for none
     * @param limit       most places returned
     */
    List<PlaceMatch> places(String searchText, boolean fuzzy, PlaceType exactFirst, int limit);

    /**
     * Our properties with this house number whose address starts with the typed text, then the ones whose address
     * resembles it, most similar first.
     *
     * @param houseNumber the leading number of the typed text
     * @param text        the typed text, trimmed
     * @param limit       most addresses returned
     */
    List<AddressMatch> addresses(int houseNumber, String text, int limit);

    /**
     * Replaces every row of the index with the current states, counties and boundary tables. Must run in a
     * transaction: readers keep seeing the previous rows until it commits, and concurrent rebuilds wait for each
     * other.
     *
     * @return rows written per place type; a type whose table does not exist is missing
     */
    Map<PlaceType, Integer> rebuildIndex();

    /** Id of the county with this five-digit FIPS code. */
    Optional<Long> countyId(String fips);

    /** Ids of the state's counties, in id order; empty when it has none (SCRUM-227). */
    List<Long> countyIdsOfState(long stateId);

    /**
     * Outline of a city, ZIP code area or neighborhood in WGS 84 (SRID 4326), exact as stored.
     *
     * @param type CITY, ZIP or NEIGHBORHOOD; its table must exist ({@link #hasTable})
     * @param id   identifier in the type's stored form ({@link PlaceType#normalizeId})
     */
    Optional<Geometry> outline(PlaceType type, String id);
}
