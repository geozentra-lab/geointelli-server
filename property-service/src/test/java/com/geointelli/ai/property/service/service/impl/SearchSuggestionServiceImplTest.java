package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.geointelli.ai.property.service.dto.SearchSuggestionsDTO;
import com.geointelli.ai.property.service.enums.PlaceType;
import com.geointelli.ai.property.service.repository.PlaceSearchReader;
import com.geointelli.ai.property.service.repository.PlaceSearchReader.AddressMatch;
import com.geointelli.ai.property.service.repository.PlaceSearchReader.PlaceMatch;

/**
 * The rules of the unified map search (SCRUM-219) that do not need the database: the input's length, its shape (ZIP
 * code, state code, address), when typos are tolerated, and the response's shape. The ranking SQL itself is checked by
 * PlaceSearchDatabaseTest.
 */
class SearchSuggestionServiceImplTest {

    private final PlaceSearchReader reader = mock(PlaceSearchReader.class);
    private final SearchSuggestionServiceImpl service = new SearchSuggestionServiceImpl(reader);

    @BeforeEach
    void index() {
        when(reader.hasTable(PlaceSearchReader.INDEX_TABLE)).thenReturn(true);
        // what place_search_text does, near enough for these inputs
        when(reader.searchText(anyString())).thenAnswer(call -> ((String) call.getArgument(0))
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  ", "a", " m  "})
    @DisplayName("Fewer than 2 characters after trimming: refused before any query")
    void tooShort(String q) {
        assertThatThrownBy(() -> service.suggest(q)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("q must have at least 2 characters");
        verifyNoInteractions(reader);
    }

    @Test
    @DisplayName("More than 100 characters: refused; spaces collapsed first")
    void tooLong() {
        assertThatThrownBy(() -> service.suggest("m".repeat(101))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("q must have at most 100 characters");
        assertThat(service.suggest(" " + "m ".repeat(50) + "  ").getQuery()).hasSize(99);
        verify(reader, never()).addresses(anyInt(), anyString(), anyInt());
    }

    @Test
    @DisplayName("A name: places only, typos tolerated from 4 characters, each with its box and data flag")
    void name() {
        when(reader.places("miami beach", true, null, 8)).thenReturn(List.of(
                new PlaceMatch(PlaceType.CITY, "1245025", "Miami Beach", "Miami Beach, FL", "FL", List.of("12086"),
                        -80.15, 25.76, -80.11, 25.87, true),
                new PlaceMatch(PlaceType.NEIGHBORHOOD, "7", "South Beach", "South Beach, Miami Beach, FL", "FL",
                        List.of("12086"), null, null, null, null, false)));

        SearchSuggestionsDTO result = service.suggest("  Miami \t Beach ");

        assertThat(result.getQuery()).isEqualTo("Miami Beach");
        assertThat(result.getFirstGroup()).isEqualTo(SearchSuggestionsDTO.PLACES);
        assertThat(result.getAddresses()).isEmpty();
        assertThat(result.getPlaces()).hasSize(2);
        var city = result.getPlaces().get(0);
        assertThat(city.getType()).isEqualTo("CITY");
        assertThat(city.getId()).isEqualTo("1245025");
        assertThat(city.getName()).isEqualTo("Miami Beach");
        assertThat(city.getLabel()).isEqualTo("Miami Beach, FL");
        assertThat(city.getState()).isEqualTo("FL");
        assertThat(city.getCounties()).containsExactly("12086");
        assertThat(city.getBbox()).containsExactly(-80.15, 25.76, -80.11, 25.87);
        assertThat(city.isHasData()).isTrue();
        assertThat(result.getPlaces().get(1).getBbox()).isNull();
        assertThat(result.getPlaces().get(1).isHasData()).isFalse();
        verify(reader, never()).addresses(anyInt(), anyString(), anyInt());
    }

    @Test
    @DisplayName("Typos are tolerated only from 4 characters and without digits")
    void fuzzyOnlyForLongerWords() {
        service.suggest("mia");
        service.suggest("miama");
        service.suggest("I-95 corridor");
        verify(reader).places("mia", false, null, 8);
        verify(reader).places("miama", true, null, 8);
        verify(reader).places("i 95 corridor", false, null, 8);
    }

    @Test
    @DisplayName("Five digits put that ZIP code first, two letters that state; neither is an address")
    void zipAndStateCodes() {
        service.suggest("33139");
        service.suggest("Fl");
        service.suggest("331");
        verify(reader).places("33139", false, PlaceType.ZIP, 8);
        verify(reader).places("fl", false, PlaceType.STATE, 8);
        verify(reader).places("331", false, null, 8);
        verify(reader, never()).addresses(anyInt(), anyString(), anyInt());
    }

    @Test
    @DisplayName("A house number then text: addresses by that number, shown first, and places still searched")
    void address() {
        when(reader.addresses(1421, "1421 bri", 5)).thenReturn(List.of(
                new AddressMatch(167663L, "1421 BRICKELL AVE, Miami, FL 33131")));

        SearchSuggestionsDTO result = service.suggest("1421  bri");

        assertThat(result.getFirstGroup()).isEqualTo(SearchSuggestionsDTO.ADDRESSES);
        assertThat(result.getAddresses()).singleElement().satisfies(address -> {
            assertThat(address.getPropertyId()).isEqualTo(167663L);
            assertThat(address.getLabel()).isEqualTo("1421 BRICKELL AVE, Miami, FL 33131");
        });
        verify(reader).places("1421 bri", false, null, 8);
    }

    @Test
    @DisplayName("A number too long for a house number, or a number alone, is not an address")
    void notAnAddress() {
        service.suggest("1234567890 main");
        service.suggest("1421");
        service.suggest("1421 ");
        verify(reader, never()).addresses(anyInt(), anyString(), anyInt());
    }

    @Test
    @DisplayName("Without the place index (V64 not applied): addresses only, no error")
    void withoutIndex() {
        when(reader.hasTable(PlaceSearchReader.INDEX_TABLE)).thenReturn(false);
        when(reader.addresses(12, "12 ocean", 5)).thenReturn(List.of(new AddressMatch(1L, "12 OCEAN DR")));

        assertThat(service.suggest("miami").getPlaces()).isEmpty();
        SearchSuggestionsDTO address = service.suggest("12 ocean");

        assertThat(address.getAddresses()).hasSize(1);
        assertThat(address.getPlaces()).isEmpty();
        verify(reader, never()).searchText(anyString());
        verify(reader, never()).places(anyString(), anyBoolean(), any(), anyInt());
    }

    @Test
    @DisplayName("Punctuation only: nothing to look up among the places")
    void punctuationOnly() {
        when(reader.searchText("--")).thenReturn("");

        assertThat(service.suggest("--").getPlaces()).isEmpty();
        verify(reader, never()).places(anyString(), anyBoolean(), any(), anyInt());
    }
}
