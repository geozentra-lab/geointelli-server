package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO;

/**
 * Suggestions of the unified map search (SCRUM-219): one input for a state, county, city, ZIP code, neighborhood or
 * address. Places come from the place-name index (migration V64, {@link PlaceSearchIndexService}), addresses from the
 * addresses of our properties.
 *
 * <p>Rules applied by every implementation:
 * <ul>
 *   <li>The input is trimmed and its spaces collapsed; it needs {@value #MIN_QUERY_LENGTH} to
 *       {@value #MAX_QUERY_LENGTH} characters. Names are compared in a search form: no case, accents, apostrophes or
 *       punctuation ("miami dade" finds Miami-Dade), and St, Ft and Mt read as Saint, Fort and Mount.</li>
 *   <li>The shape of the input decides what comes first: five digits put that ZIP code first; two letters put the
 *       state with that code first; a leading house number followed by more text ("1421 bri") puts the addresses group
 *       first. Addresses are searched only for such an input: a city or street word alone matches thousands of
 *       addresses.</li>
 *   <li>Places: names starting with the input, then names with a word starting with it ("beach" finds Miami Beach),
 *       then, for an input of at least {@value #MIN_FUZZY_LENGTH} characters without digits, names that only resemble
 *       it ("miama" finds Miami). Within each group: places with our properties first, then places in a state with
 *       properties, then the exact name, then the larger place. At most {@value #PLACE_LIMIT} places.</li>
 *   <li>Addresses: our properties with the typed house number whose address starts with the input, then those whose
 *       address resembles it. At most {@value #ADDRESS_LIMIT} addresses.</li>
 *   <li>Without the index (migration V64 not applied, or the index not built yet) only addresses are returned.</li>
 * </ul>
 */
public interface SearchSuggestionService {

    /** Shortest input searched. */
    int MIN_QUERY_LENGTH = 2;

    /** Longest input searched. */
    int MAX_QUERY_LENGTH = 100;

    /** Shortest input (in search form) for which names that only resemble it are returned. */
    int MIN_FUZZY_LENGTH = 4;

    /** Most places returned. */
    int PLACE_LIMIT = 8;

    /** Most addresses returned. */
    int ADDRESS_LIMIT = 5;

    /**
     * Places and addresses matching the input.
     *
     * @param query what the user typed so far
     * @return both groups, best first, and the group to show first
     * @throws IllegalArgumentException (answered 400) when the input is missing, shorter than
     *                                  {@value #MIN_QUERY_LENGTH} or longer than {@value #MAX_QUERY_LENGTH}
     *                                  characters
     */
    SearchSuggestionsDTO suggest(String query);
}
