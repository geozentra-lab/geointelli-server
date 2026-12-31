package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.PropertySearchMetadataDTO;
import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.dto.SearchFilterDTO;
import com.geointelli.ai.property.service.dto.SearchRangeDTO;
import com.geointelli.ai.property.service.dto.SearchSortOptionDTO;
import com.geointelli.ai.property.service.enums.SearchFilterType;
import com.geointelli.ai.property.service.util.PropertySearchOptions;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

/**
 * SCRUM-262: the search catalogue matches what the search accepts. Every advertised value is run through the real
 * search validation ({@link PropertySearchValidationServiceImpl}), so a catalogue that drifts from the search fails
 * here.
 */
class PropertySearchMetadataServiceImplTest {
    /** Request fields that are paging and sorting, described in {@code paging} and {@code sort}, not as filters. */
    private static final Set<String> NOT_FILTERS = Set.of("page", "size", "sortBy", "direction");
    private static final Set<String> BOX = Set.of("minLon", "minLat", "maxLon", "maxLat");

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private final PropertySearchValidationServiceImpl validation =
        new PropertySearchValidationServiceImpl(FACTORY.getValidator());
    private final PropertySearchMetadataDTO metadata = new PropertySearchMetadataServiceImpl().metadata();
    private final Map<String, SearchFilterDTO> byName =
        metadata.filters().stream().collect(Collectors.toMap(SearchFilterDTO::name, Function.identity()));

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @Test
    void everySearchParameterIsAdvertisedAndNothingElse() {
        Set<String> parameters = Arrays.stream(PropertySearchRequest.class.getDeclaredFields())
            .filter(field -> !Modifier.isStatic(field.getModifiers()))
            .map(Field::getName).filter(name -> !NOT_FILTERS.contains(name)).collect(Collectors.toSet());

        assertThat(byName.keySet()).isEqualTo(parameters);
        assertThat(metadata.filters()).hasSize(byName.size()); // no name twice
    }

    @Test
    void everyExampleIsAcceptedBySearchValidation() {
        for (SearchFilterDTO filter : metadata.filters()) {
            PropertySearchRequest request = withExample(filter);
            assertThatCode(() -> validation.validate(request)).as(filter.name()).doesNotThrowAnyException();
        }
    }

    @Test
    void everyAllowedValueIsAcceptedAndAnOtherIsRefused() {
        for (String status : byName.get("listingStatus").allowedValues()) {
            PropertySearchRequest request = new PropertySearchRequest();
            request.setListingStatus(List.of(status.toLowerCase()));
            assertThatCode(() -> validation.validate(request)).as(status).doesNotThrowAnyException();
        }
        assertThat(byName.get("listingStatus").allowedValues()).containsExactlyElementsOf(
            PropertySearchOptions.LISTING_STATUSES).doesNotContain("FOR_RENT");
        PropertySearchRequest rental = new PropertySearchRequest();
        rental.setListingStatus(List.of("FOR_RENT"));
        assertThatThrownBy(() -> validation.validate(rental)).isInstanceOf(IllegalArgumentException.class);

        for (String type : byName.get("placeType").allowedValues()) {
            PropertySearchRequest request = new PropertySearchRequest();
            request.setPlaceType(type);
            request.setPlaceId("not an id");
            assertThatThrownBy(() -> validation.validate(request)).as(type)
                .hasMessageStartingWith("placeId of a " + type); // the type itself is accepted
        }
    }

    @Test
    void boundsAreTheOnesSearchValidationEnforces() {
        for (SearchFilterDTO filter : metadata.filters()) {
            if (filter.min() != null) {
                assertAccepted(filter, filter.min());
                assertRefused(filter, filter.min().subtract(step(filter)));
            }
            if (filter.max() != null) {
                assertAccepted(filter, filter.max());
                assertRefused(filter, filter.max().add(step(filter)));
            }
            if (filter.maxLength() != null) {
                assertThat(FACTORY.getValidator().validateValue(PropertySearchRequest.class, filter.name(),
                    "a".repeat(filter.maxLength()))).as(filter.name()).isEmpty();
                assertThatThrownBy(() -> validation.validate(with(filter, "a".repeat(filter.maxLength() + 1))))
                    .as(filter.name()).isInstanceOf(IllegalArgumentException.class);
            }
            if (filter.maxItems() != null) {
                List<String> tooMany = Collections.nCopies(filter.maxItems() + 1, filter.allowedValues().get(0));
                assertThatThrownBy(() -> validation.validate(with(filter, String.join(",", tooMany))))
                    .as(filter.name()).isInstanceOf(IllegalArgumentException.class);
            }
        }
        assertThat(byName.get("minBedrooms").min()).isEqualByComparingTo("0");
        assertThat(byName.get("countyId").min()).isEqualByComparingTo("1");
        assertThat(byName.get("maxYearBuilt").max()).isEqualByComparingTo("9999");
        assertThat(byName.get("minLon").min()).isEqualByComparingTo("-180");
        assertThat(byName.get("address").maxLength()).isEqualTo(255);
        assertThat(byName.get("listingStatus").maxItems()).isEqualTo(5);
        assertThat(byName.get("placeId").maxLength()).isEqualTo(20);
        assertThat(byName.get("placeType").maxLength()).isNull();
    }

    @Test
    void rangesPairExistingFiltersAndRefuseAMinimumAboveTheMaximum() {
        assertThat(metadata.ranges()).extracting(SearchRangeDTO::name).containsExactly(
            "bedrooms", "bathrooms", "livingArea", "yearBuilt", "lotSize", "zentraValue", "askingPrice");
        for (SearchRangeDTO range : metadata.ranges()) {
            SearchFilterDTO min = byName.get(range.minParam());
            SearchFilterDTO max = byName.get(range.maxParam());
            assertThat(min).as(range.minParam()).isNotNull();
            assertThat(max).as(range.maxParam()).isNotNull();
            assertThat(range.inclusive()).isTrue();
            assertThat(min.unit()).isEqualTo(range.unit()).isEqualTo(max.unit());

            PropertySearchRequest equal = new PropertySearchRequest();
            set(equal, min.name(), min.example());
            set(equal, max.name(), min.example()); // both ends included: min = max is a valid range
            assertThatCode(() -> validation.validate(equal)).as(range.name()).doesNotThrowAnyException();

            PropertySearchRequest reversed = new PropertySearchRequest();
            set(reversed, min.name(), max.example());
            set(reversed, max.name(), min.example());
            assertThatThrownBy(() -> validation.validate(reversed)).as(range.name())
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void zentraValueAndAskingPriceAreSeparateFilters() {
        assertThat(byName.get("minPrice").label()).contains("ZentraValue");
        assertThat(byName.get("minPrice").description()).contains("estimated").contains("Not the seller's asking price");
        assertThat(byName.get("minListPrice").label()).contains("Asking price");
        assertThat(byName.get("minListPrice").description()).contains("current listing");
        assertThat(byName.get("priceReduced").type()).isEqualTo(SearchFilterType.BOOLEAN);
        assertThat(byName.get("priceReduced").description()).contains("false or left out applies no filter");
    }

    @Test
    void pairedParametersAreDeclaredTogether() {
        assertThat(byName.get("placeType").requires()).containsExactly("placeId");
        assertThat(byName.get("placeId").requires()).containsExactly("placeType");
        assertThat(byName.get("minLon").requires()).containsExactly("minLat", "maxLon", "maxLat");

        PropertySearchRequest alone = new PropertySearchRequest();
        alone.setPlaceType("CITY");
        assertThatThrownBy(() -> validation.validate(alone)).hasMessageContaining("together");
        PropertySearchRequest partBox = new PropertySearchRequest();
        partBox.setMinLon(new BigDecimal("-80.2"));
        assertThatThrownBy(() -> validation.validate(partBox)).hasMessageContaining("together");
    }

    @Test
    void sortOptionsAreTheOnesTheSearchAccepts() {
        assertThat(metadata.sort().fields()).extracting(SearchSortOptionDTO::value)
            .containsExactly("id", "bedrooms", "bathrooms", "livingAreaSqft", "lotSize", "yearBuilt");
        for (SearchSortOptionDTO field : metadata.sort().fields()) {
            for (String direction : metadata.sort().directions()) {
                PropertySearchRequest request = new PropertySearchRequest();
                request.setSortBy(field.value());
                request.setDirection(direction);
                assertThatCode(() -> validation.validate(request)).as(field.value() + " " + direction)
                    .doesNotThrowAnyException();
            }
        }
        PropertySearchRequest internalName = new PropertySearchRequest();
        internalName.setSortBy("bedroomCount");
        assertThatThrownBy(() -> validation.validate(internalName)).hasMessageStartingWith("sortBy must be");
        PropertySearchRequest sideways = new PropertySearchRequest();
        sideways.setDirection("sideways");
        assertThatThrownBy(() -> validation.validate(sideways)).hasMessageStartingWith("direction must be");

        PropertySearchRequest defaults = new PropertySearchRequest();
        assertThat(metadata.sort().defaultSortBy()).isEqualTo(defaults.getSortBy());
        assertThat(metadata.sort().defaultDirection()).isEqualTo(defaults.getDirection());
        assertThat(metadata.sort().directions()).containsExactly("asc", "desc");
    }

    @Test
    void pagingMatchesTheSearch() {
        PropertySearchRequest defaults = new PropertySearchRequest();
        assertThat(metadata.paging().defaultSize()).isEqualTo(defaults.getSize()).isEqualTo(20);
        assertThat(metadata.paging().firstPage()).isEqualTo(defaults.getPage()).isZero();
        assertThat(metadata.paging().maxSize()).isEqualTo(100);

        PropertySearchRequest largest = new PropertySearchRequest();
        largest.setSize(metadata.paging().maxSize());
        assertThatCode(() -> validation.validate(largest)).doesNotThrowAnyException();
        PropertySearchRequest tooLarge = new PropertySearchRequest();
        tooLarge.setSize(metadata.paging().maxSize() + 1);
        assertThatThrownBy(() -> validation.validate(tooLarge)).hasMessageStartingWith("size");
    }

    @Test
    void theAnswerIsAlwaysTheSameAndShowsNoInternalNames() throws Exception {
        PropertySearchMetadataDTO again = new PropertySearchMetadataServiceImpl().metadata();
        assertThat(again).isEqualTo(metadata);

        String json = new ObjectMapper().writeValueAsString(metadata);
        assertThat(json).isEqualTo(new ObjectMapper().writeValueAsString(again));
        for (String internal : List.of("bedroomCount", "bathroomCount", "buildingHeatedArea", "dorDescription",
                "neighborhoodDescription", "listing_observations", "SELECT ", "com.geointelli")) {
            assertThat(json).as(internal).doesNotContain(internal);
        }
        assertThat(metadata.notes()).anyMatch(note -> note.contains("does not mean every area has data"));
    }

    private PropertySearchRequest withExample(SearchFilterDTO filter) {
        PropertySearchRequest request = with(filter, filter.example());
        for (String other : filter.requires()) set(request, other, byName.get(other).example());
        return request;
    }

    private void assertAccepted(SearchFilterDTO filter, BigDecimal value) {
        PropertySearchRequest request = with(filter, value.toPlainString());
        if (BOX.contains(filter.name())) {
            // one edge at a bound: its own rule allows it (a whole box also needs min < max)
            Object bound = field(request, filter.name());
            assertThat(FACTORY.getValidator().validateValue(PropertySearchRequest.class, filter.name(), bound))
                .as(filter.name() + "=" + value).isEmpty();
            return;
        }
        for (String other : filter.requires()) set(request, other, byName.get(other).example());
        assertThatCode(() -> validation.validate(request)).as(filter.name() + "=" + value).doesNotThrowAnyException();
    }

    private void assertRefused(SearchFilterDTO filter, BigDecimal value) {
        PropertySearchRequest request = with(filter, value.toPlainString());
        assertThatThrownBy(() -> validation.validate(request)).as(filter.name() + "=" + value)
            .isInstanceOf(IllegalArgumentException.class);
    }

    private static Object field(PropertySearchRequest request, String name) {
        try {
            Field field = PropertySearchRequest.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(request);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BigDecimal step(SearchFilterDTO filter) {
        return filter.type() == SearchFilterType.INTEGER ? BigDecimal.ONE : new BigDecimal("0.01");
    }

    private static PropertySearchRequest with(SearchFilterDTO filter, String value) {
        PropertySearchRequest request = new PropertySearchRequest();
        set(request, filter.name(), value);
        return request;
    }

    /** Sets a request field from its query-string form, as Spring binds it. */
    private static void set(PropertySearchRequest request, String name, String value) {
        try {
            Field field = PropertySearchRequest.class.getDeclaredField(name);
            field.setAccessible(true);
            Class<?> type = field.getType();
            Object converted;
            if (type == String.class) converted = value;
            else if (type == Long.class) converted = Long.valueOf(value);
            else if (type == Integer.class) converted = Integer.valueOf(value);
            else if (type == BigDecimal.class) converted = new BigDecimal(value);
            else if (type == Boolean.class) converted = Boolean.valueOf(value);
            else if (type == List.class) converted = new ArrayList<>(List.of(value.split(",")));
            else throw new IllegalArgumentException("No conversion for " + type);
            field.set(request, converted);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
