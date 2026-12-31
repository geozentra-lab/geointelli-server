package com.geointelli.ai.property.service.service.impl;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import com.geointelli.ai.property.service.dto.PropertySearchMetadataDTO;
import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.dto.SearchFilterDTO;
import com.geointelli.ai.property.service.dto.SearchPagingDTO;
import com.geointelli.ai.property.service.dto.SearchRangeDTO;
import com.geointelli.ai.property.service.dto.SearchSortDTO;
import com.geointelli.ai.property.service.dto.SearchSortOptionDTO;
import com.geointelli.ai.property.service.enums.PlaceType;
import com.geointelli.ai.property.service.enums.SearchFilterType;
import com.geointelli.ai.property.service.service.PropertySearchMetadataService;
import com.geointelli.ai.property.service.util.PropertySearchOptions;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Builds the search catalogue once, when the application starts. The parameter names are the fields of
 * {@link PropertySearchRequest}, the bounds are read from that class's validation annotations, and the sort fields,
 * listing statuses and page sizes come from {@link PropertySearchOptions}, so the catalogue follows the search when
 * its rules change. Labels, groups, units and descriptions are written here.
 */
@Service
public class PropertySearchMetadataServiceImpl implements PropertySearchMetadataService {
    private static final String PLACE = "PLACE";
    private static final String PROPERTY = "PROPERTY";
    private static final String PRICE = "PRICE";
    private static final String USD = "USD";
    private static final String SQFT = "SQFT";
    private static final String YEAR = "YEAR";
    private static final String DEGREES = "DEGREES";
    private static final List<String> BOX = List.of("minLon", "minLat", "maxLon", "maxLat");

    /** Label and description of every sort alias of {@link PropertySearchOptions#SORT_FIELDS}. */
    private static final Map<String, String[]> SORT_TEXT = Map.of(
        "id", new String[] {"Default order", "Internal property order; stable from page to page"},
        "bedrooms", new String[] {"Bedrooms", "Number of bedrooms"},
        "bathrooms", new String[] {"Bathrooms", "Number of bathrooms"},
        "livingAreaSqft", new String[] {"Living area", "Heated living area in square feet"},
        "lotSize", new String[] {"Lot size", "Lot size in square feet"},
        "yearBuilt", new String[] {"Year built", "Year built; years that are not a valid year count as missing"});

    private final PropertySearchMetadataDTO metadata = build();

    @Override
    public PropertySearchMetadataDTO metadata() {
        return metadata;
    }

    private static PropertySearchMetadataDTO build() {
        return new PropertySearchMetadataDTO(filters(), ranges(), sort(), paging(), notes());
    }

    private static List<SearchFilterDTO> filters() {
        List<SearchFilterDTO> filters = new ArrayList<>();
        filters.add(text("state", "State", PLACE, "FL",
            "Two-letter state code or state name, any letter case; keeps the properties of the state's counties"));
        filters.add(number("countyId", "County", PLACE, SearchFilterType.INTEGER, null, "1",
            "Internal county id; keeps the properties of that county"));
        filters.add(text("city", "City", PLACE, "Miami",
            "City of the property's address, exact name, any letter case"));
        filters.add(text("zip", "ZIP code", PLACE, "33139", "ZIP code of the property's address, exact"));
        filters.add(text("address", "Address", PLACE, "Ocean Dr",
            "Part of the property's street address, any letter case"));
        filters.add(text("neighborhood", "Neighborhood", PLACE, "South Beach",
            "Neighborhood name or code stored with the property, exact, any letter case"));
        filters.add(filter("placeType", "Map place type", PLACE, SearchFilterType.ENUM, null,
            Arrays.stream(PlaceType.values()).map(Enum::name).toList(), List.of("placeId"), "CITY",
            "Type of a place picked in the map search; a state or county keeps the properties of its counties, "
                + "any other place the properties inside its outline"));
        filters.add(filter("placeId", "Map place id", PLACE, SearchFilterType.TEXT, null, List.of(),
            List.of("placeType"), "1245000", "Id of the map place, as the map search returns it: "
                + String.join("; ", Arrays.stream(PlaceType.values())
                    .map(type -> type.name() + " " + type.idFormat()).toList())));
        filters.add(box("minLon", "West edge", "-80.20"));
        filters.add(box("minLat", "South edge", "25.70"));
        filters.add(box("maxLon", "East edge", "-80.10"));
        filters.add(box("maxLat", "North edge", "25.80"));

        filters.add(text("propertyType", "Property type", PROPERTY, "SINGLE FAMILY",
            "Land-use description of the property, exact, any letter case"));
        filters.add(text("dorCode", "Land-use code", PROPERTY, "0100",
            "Land-use code of the property, exact, any letter case"));
        filters.add(number("minBedrooms", "Bedrooms (minimum)", PROPERTY, SearchFilterType.DECIMAL, null, "3",
            "Lowest number of bedrooms"));
        filters.add(number("maxBedrooms", "Bedrooms (maximum)", PROPERTY, SearchFilterType.DECIMAL, null, "5",
            "Highest number of bedrooms"));
        filters.add(number("minBathrooms", "Bathrooms (minimum)", PROPERTY, SearchFilterType.DECIMAL, null, "2",
            "Lowest number of bathrooms"));
        filters.add(number("maxBathrooms", "Bathrooms (maximum)", PROPERTY, SearchFilterType.DECIMAL, null, "3.5",
            "Highest number of bathrooms"));
        filters.add(number("minLivingAreaSqft", "Living area (minimum)", PROPERTY, SearchFilterType.DECIMAL, SQFT,
            "1200", "Smallest heated living area"));
        filters.add(number("maxLivingAreaSqft", "Living area (maximum)", PROPERTY, SearchFilterType.DECIMAL, SQFT,
            "3000", "Largest heated living area"));
        filters.add(number("minYearBuilt", "Year built (from)", PROPERTY, SearchFilterType.INTEGER, YEAR, "1990",
            "Earliest year built; properties without a valid year built never match"));
        filters.add(number("maxYearBuilt", "Year built (to)", PROPERTY, SearchFilterType.INTEGER, YEAR, "2020",
            "Latest year built; properties without a valid year built never match"));
        filters.add(number("minLotSize", "Lot size (minimum)", PROPERTY, SearchFilterType.DECIMAL, SQFT, "5000",
            "Smallest lot"));
        filters.add(number("maxLotSize", "Lot size (maximum)", PROPERTY, SearchFilterType.DECIMAL, SQFT, "20000",
            "Largest lot"));

        filters.add(number("minPrice", "ZentraValue (minimum)", PRICE, SearchFilterType.DECIMAL, USD, "300000",
            "Lowest ZentraValue, the platform's estimated value; only properties with a supported or limited "
                + "estimate match. Not the seller's asking price"));
        filters.add(number("maxPrice", "ZentraValue (maximum)", PRICE, SearchFilterType.DECIMAL, USD, "500000",
            "Highest ZentraValue; see minPrice"));
        filters.add(number("minListPrice", "Asking price (minimum)", PRICE, SearchFilterType.DECIMAL, USD, "300000",
            "Lowest asking price of the property's current listing (the seller's price); properties without a "
                + "current listing or without an asking price never match"));
        filters.add(number("maxListPrice", "Asking price (maximum)", PRICE, SearchFilterType.DECIMAL, USD, "500000",
            "Highest asking price of the current listing; see minListPrice"));
        filters.add(filter("listingStatus", "Listing status", PRICE, SearchFilterType.ENUM_LIST, null,
            PropertySearchOptions.LISTING_STATUSES, List.of(), "FOR_SALE,PENDING",
            "Statuses of the current listing to keep, comma-separated, any letter case; properties without a "
                + "current listing never match"));
        filters.add(filter("priceReduced", "Price reduced", PRICE, SearchFilterType.BOOLEAN, null, List.of(),
            List.of(), "true", "true keeps only properties whose current listing asks less than its first known "
                + "asking price (a recorded reduction). false or left out applies no filter: it does not keep "
                + "properties without a reduction, and properties whose reduction is unknown are not dropped"));
        return List.copyOf(filters);
    }

    private static List<SearchRangeDTO> ranges() {
        return List.of(
            range("bedrooms", "Bedrooms", "minBedrooms", "maxBedrooms", null),
            range("bathrooms", "Bathrooms", "minBathrooms", "maxBathrooms", null),
            range("livingArea", "Living area", "minLivingAreaSqft", "maxLivingAreaSqft", SQFT),
            range("yearBuilt", "Year built", "minYearBuilt", "maxYearBuilt", YEAR),
            range("lotSize", "Lot size", "minLotSize", "maxLotSize", SQFT),
            range("zentraValue", "ZentraValue (estimated value)", "minPrice", "maxPrice", USD),
            range("askingPrice", "Asking price (current listing)", "minListPrice", "maxListPrice", USD));
    }

    private static SearchSortDTO sort() {
        List<SearchSortOptionDTO> fields = PropertySearchOptions.SORT_FIELDS.keySet().stream().map(alias -> {
            String[] text = SORT_TEXT.get(alias);
            if (text == null) throw new IllegalStateException("No catalogue label for sort field " + alias);
            return new SearchSortOptionDTO(alias, text[0], text[1]);
        }).toList();
        return new SearchSortDTO("sortBy", "direction", fields, PropertySearchOptions.DIRECTIONS,
            PropertySearchOptions.DEFAULT_SORT_BY, PropertySearchOptions.DEFAULT_DIRECTION,
            "Properties without a value for the sort field come last in both directions; equal values are "
                + "ordered by id in the same direction. sortBy is case-sensitive; direction accepts any letter case");
    }

    private static SearchPagingDTO paging() {
        return new SearchPagingDTO("page", "size", 0, PropertySearchOptions.DEFAULT_PAGE_SIZE,
            PropertySearchOptions.MAX_PAGE_SIZE);
    }

    private static List<String> notes() {
        return List.of(
            "Filters are combined: a property must match every filter given. A filter left out does not restrict "
                + "the search.",
            "Range ends are inclusive. Either end may be given alone; when both are given the minimum must not "
                + "exceed the maximum. A property without a value for a range never matches that range.",
            "minPrice/maxPrice filter by the ZentraValue (the platform's estimate); minListPrice/maxListPrice, "
                + "listingStatus and priceReduced filter by the seller's current listing. They are independent.",
            "minLon, minLat, maxLon and maxLat are given together, with minLon < maxLon and minLat < maxLat; boxes "
                + "crossing the antimeridian are not supported.",
            "A supported filter does not mean every area has data for it: characteristics, estimates and listings "
                + "are not available for every property, county or state, so a filter can leave few or no results.",
            "An invalid value is answered with 400 and a message naming the parameter.");
    }

    private static SearchFilterDTO text(String name, String label, String group, String example, String description) {
        return filter(name, label, group, SearchFilterType.TEXT, null, List.of(), List.of(), example, description);
    }

    private static SearchFilterDTO number(String name, String label, String group, SearchFilterType type, String unit,
            String example, String description) {
        return filter(name, label, group, type, unit, List.of(), List.of(), example, description);
    }

    private static SearchFilterDTO box(String name, String label, String example) {
        List<String> others = BOX.stream().filter(other -> !other.equals(name)).toList();
        return filter(name, label, PLACE, SearchFilterType.DECIMAL, DEGREES, List.of(), others, example,
            label + " of a map box (WGS 84 degrees); keeps the properties inside the box");
    }

    private static SearchRangeDTO range(String name, String label, String minParam, String maxParam, String unit) {
        return new SearchRangeDTO(name, label, minParam, maxParam, unit, true,
            label + " from " + minParam + " to " + maxParam + ", both included");
    }

    /** A filter whose bounds are read from the validation annotations of the request field of the same name. */
    private static SearchFilterDTO filter(String name, String label, String group, SearchFilterType type, String unit,
            List<String> allowedValues, List<String> requires, String example, String description) {
        Field field = requestField(name);
        BigDecimal min = null;
        BigDecimal max = null;
        Integer maxLength = null;
        Integer maxItems = null;
        if (field.getAnnotation(DecimalMin.class) != null) min = new BigDecimal(field.getAnnotation(DecimalMin.class).value());
        if (field.getAnnotation(DecimalMax.class) != null) max = new BigDecimal(field.getAnnotation(DecimalMax.class).value());
        if (field.getAnnotation(Min.class) != null) min = BigDecimal.valueOf(field.getAnnotation(Min.class).value());
        if (field.getAnnotation(Max.class) != null) max = BigDecimal.valueOf(field.getAnnotation(Max.class).value());
        if (field.getAnnotation(Positive.class) != null) min = BigDecimal.ONE;
        Size size = field.getAnnotation(Size.class);
        if (size != null && size.max() != Integer.MAX_VALUE) {
            if (List.class.isAssignableFrom(field.getType())) maxItems = size.max();
            else if (type == SearchFilterType.TEXT) maxLength = size.max(); // an ENUM is bounded by its values
        }
        return new SearchFilterDTO(name, label, group, type, unit, allowedValues, min, max, maxLength, maxItems,
            requires, example, description);
    }

    private static Field requestField(String name) {
        try {
            return PropertySearchRequest.class.getDeclaredField(name);
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("The search has no parameter " + name, e);
        }
    }
}
