package com.geointelli.ai.property.service.service.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO;
import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO.AddressSuggestionDTO;
import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO.PlaceSuggestionDTO;
import com.geointelli.ai.property.service.enums.PlaceType;
import com.geointelli.ai.property.service.repository.PlaceSearchReader;
import com.geointelli.ai.property.service.repository.PlaceSearchReader.PlaceMatch;
import com.geointelli.ai.property.service.service.SearchSuggestionService;

import lombok.RequiredArgsConstructor;

/** {@link SearchSuggestionService} on the place-name index and the addresses of {@link PlaceSearchReader}. */
@Service
@RequiredArgsConstructor
public class SearchSuggestionServiceImpl implements SearchSuggestionService {

    /** Five digits: a ZIP code. */
    private static final Pattern ZIP_CODE = Pattern.compile("^[0-9]{5}$");
    /** Two letters: a state code. */
    private static final Pattern STATE_CODE = Pattern.compile("^[A-Za-z]{2}$");
    /** A house number (at most 9 digits, so it fits the column) followed by more text: an address. */
    private static final Pattern ADDRESS = Pattern.compile("^([0-9]{1,9}) \\S.*$");
    private static final Pattern DIGIT = Pattern.compile("[0-9]");

    private final PlaceSearchReader reader;

    @Override
    public SearchSuggestionsDTO suggest(String query) {
        String text = query == null ? "" : query.trim().replaceAll("\\s+", " ");
        if (text.length() < MIN_QUERY_LENGTH) {
            throw new IllegalArgumentException("q must have at least " + MIN_QUERY_LENGTH + " characters");
        }
        if (text.length() > MAX_QUERY_LENGTH) {
            throw new IllegalArgumentException("q must have at most " + MAX_QUERY_LENGTH + " characters");
        }
        SearchSuggestionsDTO result = new SearchSuggestionsDTO();
        result.setQuery(text);
        Matcher address = ADDRESS.matcher(text);
        if (address.matches()) {
            result.setFirstGroup(SearchSuggestionsDTO.ADDRESSES);
            reader.addresses(Integer.parseInt(address.group(1)), text, ADDRESS_LIMIT).forEach(match ->
                    result.getAddresses().add(new AddressSuggestionDTO(match.propertyId(), match.label())));
        }
        if (reader.hasTable(PlaceSearchReader.INDEX_TABLE)) {
            String searchText = reader.searchText(text);
            if (!searchText.isEmpty()) {
                boolean fuzzy = searchText.length() >= MIN_FUZZY_LENGTH && !DIGIT.matcher(searchText).find();
                PlaceType first = ZIP_CODE.matcher(text).matches() ? PlaceType.ZIP
                        : STATE_CODE.matcher(text).matches() ? PlaceType.STATE : null;
                reader.places(searchText, fuzzy, first, PLACE_LIMIT).forEach(match ->
                        result.getPlaces().add(place(match)));
            }
        }
        return result;
    }

    private static PlaceSuggestionDTO place(PlaceMatch match) {
        List<Double> bbox = match.minLng() == null ? null
                : List.of(match.minLng(), match.minLat(), match.maxLng(), match.maxLat());
        return new PlaceSuggestionDTO(match.type().name(), match.id(), match.name(), match.label(), match.stateCode(),
                new ArrayList<>(match.counties()), bbox, match.hasData());
    }
}
