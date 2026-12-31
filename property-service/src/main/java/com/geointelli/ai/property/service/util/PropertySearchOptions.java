package com.geointelli.ai.property.service.util;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The fixed options of the property search, kept in one place: the search validation, the search query and the
 * search catalogue ({@code GET /api/properties/search/metadata}, SCRUM-262) all read them from here, so the
 * catalogue cannot advertise an option the search refuses.
 */
public final class PropertySearchOptions {

    /** Page size when the request gives none. */
    public static final int DEFAULT_PAGE_SIZE = 20;

    /** Largest page size a search accepts. */
    public static final int MAX_PAGE_SIZE = 100;

    /** Sort field when the request gives none. */
    public static final String DEFAULT_SORT_BY = "id";

    /** Sort direction when the request gives none. */
    public static final String DEFAULT_DIRECTION = "asc";

    /** Sort directions a search accepts, in any letter case. */
    public static final List<String> DIRECTIONS = List.of("asc", "desc");

    /**
     * Sort aliases a search accepts, in the order they are listed, mapped to the property field each one sorts by.
     * {@code yearBuilt} sorts by the valid year only (see the search query).
     */
    public static final Map<String, String> SORT_FIELDS = sortFields();

    /** Listing statuses a search can ask for: the ones stored in listings (V66), in the order they are listed. */
    public static final List<String> LISTING_STATUSES = List.of("FOR_SALE", "PENDING", "SOLD", "OFF_MARKET", "OTHER");

    private static final Set<String> LISTING_STATUS_SET = Set.copyOf(LISTING_STATUSES);

    private PropertySearchOptions() {
    }

    /** Whether {@code sortBy} is a sort alias the search accepts (exact letter case). */
    public static boolean isSortField(String sortBy) {
        return sortBy != null && SORT_FIELDS.containsKey(sortBy);
    }

    /** Whether {@code status}, already trimmed and upper-cased, is a listing status the search accepts. */
    public static boolean isListingStatus(String status) {
        return status != null && LISTING_STATUS_SET.contains(status);
    }

    private static Map<String, String> sortFields() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("id", "id");
        fields.put("bedrooms", "bedroomCount");
        fields.put("bathrooms", "bathroomCount");
        fields.put("livingAreaSqft", "buildingHeatedArea");
        fields.put("lotSize", "lotSize");
        fields.put("yearBuilt", "yearBuilt");
        return Collections.unmodifiableMap(fields);
    }
}
