package com.geointelli.ai.property.service.dto;

import java.util.ArrayList;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Suggestions of the unified map search (SCRUM-219), as returned by {@code GET /api/search/suggest}: the places and
 * the addresses matching what the user typed so far, in two groups. {@code firstGroup} says which group the dropdown
 * shows first, from the shape of the input.
 */
@Data
public class SearchSuggestionsDTO {

    /** The places group is shown first. */
    public static final String PLACES = "PLACES";
    /** The addresses group is shown first: the input starts with a house number. */
    public static final String ADDRESSES = "ADDRESSES";

    @Schema(description = "The text searched, trimmed", example = "mia")
    private String query;

    @Schema(description = "Group to show first: ADDRESSES when the input starts with a house number, PLACES otherwise",
            example = "PLACES")
    private String firstGroup = PLACES;

    @Schema(description = "Matching states, counties, cities, ZIP code areas and neighborhoods, best first")
    private List<PlaceSuggestionDTO> places = new ArrayList<>();

    @Schema(description = "Matching addresses of our properties, best first; only for an input starting with a house "
            + "number")
    private List<AddressSuggestionDTO> addresses = new ArrayList<>();

    /** A place: picking it fits the map to its box and filters the property search by it. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PlaceSuggestionDTO {

        @Schema(description = "STATE, COUNTY, CITY, ZIP or NEIGHBORHOOD", example = "CITY")
        private String type;

        @Schema(description = "Stable identifier, the one the other endpoints take: state code, five-digit county FIPS "
                + "code, Census place GEOID, ZIP code or neighborhood id; with type, the property search's placeType "
                + "and placeId", example = "1245000")
        private String id;

        @Schema(description = "Name of the place", example = "Miami")
        private String name;

        @Schema(description = "What the dropdown shows, with the state; census designated places are marked "
                + "\"(community)\"", example = "Miami, FL")
        private String label;

        @Schema(description = "Two-letter code of its state", example = "FL")
        private String state;

        @Schema(description = "Five-digit FIPS codes of the counties it lies in; empty for a state",
                example = "[\"12086\"]")
        private List<String> counties = new ArrayList<>();

        @Schema(description = "Bounding box [minLng, minLat, maxLng, maxLat] in WGS 84; null when no outline is stored",
                example = "[-80.32, 25.71, -80.14, 25.86]")
        private List<Double> bbox;

        @Schema(description = "At least one of our properties lies in the place", example = "true")
        private boolean hasData;
    }

    /** An address of one of our properties: picking it opens the property. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AddressSuggestionDTO {

        @Schema(description = "The property", example = "167663")
        private Long propertyId;

        @Schema(description = "Its address", example = "1395 BRICKELL AVE, Miami, FL 33131")
        private String label;
    }
}
