package com.geointelli.ai.property.service.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO;
import com.geointelli.ai.property.service.service.SearchSuggestionService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * The unified map search (SCRUM-219): one input for a state, county, city, ZIP code, neighborhood or address. Any
 * signed-in caller can use it: places and addresses are not a user's data.
 */
@RestController
@RequestMapping("/api/search")
@RequiredArgsConstructor
@Tag(name = "Search", description = "One input for a state, county, city, ZIP code, neighborhood or address. "
        + "Invalid input 400, no token 401.")
public class SearchController {

    private final SearchSuggestionService service;

    /**
     * Places and addresses matching what the user typed so far.
     *
     * @param q the input, 2 to 100 characters after trimming
     * @return 200 with both groups, best first, and the group to show first
     */
    @GetMapping("/suggest")
    @Operation(summary = "Suggestions for the map's search box", description = "Places: states, counties, cities and "
            + "census designated places (labelled \"(community)\"), ZIP code areas (Census ZCTA) and official "
            + "neighborhoods, each with its type, stable id (state code, county FIPS, place GEOID, ZIP code or "
            + "neighborhood id; with the type, the property search's placeType and placeId), label with the state, "
            + "counties, bounding box and hasData. Names match without case, accents or punctuation, by prefix, then "
            + "by a word inside the name, then (4 characters or more, no digits) by resemblance for typos; places "
            + "with our properties first, then larger places. Five digits put that ZIP first, two letters that "
            + "state. Addresses of our properties are searched only for an input starting with a house number, and "
            + "then come first (firstGroup ADDRESSES). At most 8 places and 5 addresses.")
    @ApiResponse(responseCode = "200", description = "The suggestions; places empty when the place index is not built")
    @ApiResponse(responseCode = "400", description = "q missing, shorter than 2 or longer than 100 characters")
    @ApiResponse(responseCode = "401", description = "No or invalid token")
    public SearchSuggestionsDTO suggest(
            @Parameter(description = "What the user typed so far", example = "mia") @RequestParam String q) {
        return service.suggest(q);
    }
}
