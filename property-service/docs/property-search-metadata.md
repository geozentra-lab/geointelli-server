# Property search catalogue (SCRUM-262)

`GET /api/properties/search/metadata` lists the options `GET /api/properties/search` accepts: the filter
parameters with their labels, value types, units, allowed values and validation bounds; the min/max pairs; the
`sortBy` values and directions; and the default and maximum page size. The Explore page builds its filter and sort
controls from this answer instead of keeping its own copy of the backend rules.

- Public, like the search: it works without a bearer token and answers the same to every caller (no user data).
- Built once when the application starts. It reads **no** property, listing or other data, runs no count or
  aggregation and calls no outside provider.
- It describes what the search **accepts**, not what data exists: a supported filter does not mean every area has
  data for it (see [Notes](#notes)).
- It lists only what master's search implements. A filter added later (for example the amenity filters of SCRUM-124)
  appears here once it is a field of `PropertySearchRequest` (see [Adding a filter](#adding-a-filter)).

## Answer

```json
{
  "filters": [
    { "name": "state", "label": "State", "group": "PLACE", "type": "TEXT", "unit": null, "allowedValues": [],
      "min": null, "max": null, "maxLength": 100, "maxItems": null, "requires": [], "example": "FL",
      "description": "Two-letter state code or state name, any letter case; keeps the properties of the state's counties" },
    { "name": "minBedrooms", "label": "Bedrooms (minimum)", "group": "PROPERTY", "type": "DECIMAL", "unit": null,
      "allowedValues": [], "min": 0, "max": null, "maxLength": null, "maxItems": null, "requires": [],
      "example": "3", "description": "Lowest number of bedrooms" },
    { "name": "listingStatus", "label": "Listing status", "group": "PRICE", "type": "ENUM_LIST", "unit": null,
      "allowedValues": ["FOR_SALE", "PENDING", "SOLD", "OFF_MARKET", "OTHER"], "min": null, "max": null,
      "maxLength": null, "maxItems": 5, "requires": [], "example": "FOR_SALE,PENDING", "description": "..." }
  ],
  "ranges": [
    { "name": "bedrooms", "label": "Bedrooms", "minParam": "minBedrooms", "maxParam": "maxBedrooms", "unit": null,
      "inclusive": true, "description": "Bedrooms from minBedrooms to maxBedrooms, both included" }
  ],
  "sort": {
    "sortByParam": "sortBy", "directionParam": "direction",
    "fields": [ { "value": "id", "label": "Default order", "description": "..." },
                { "value": "bedrooms", "label": "Bedrooms", "description": "Number of bedrooms" } ],
    "directions": ["asc", "desc"], "defaultSortBy": "id", "defaultDirection": "asc",
    "description": "Properties without a value for the sort field come last in both directions; ..."
  },
  "paging": { "pageParam": "page", "sizeParam": "size", "firstPage": 0, "defaultSize": 20, "maxSize": 100 },
  "notes": [ "Filters are combined: a property must match every filter given. ...", "..." ]
}
```

(shortened: the real answer has every filter, range and sort field.)

| Field | Meaning |
|---|---|
| `filters[].name` | query parameter of the search, exactly as the search reads it |
| `filters[].group` | `PLACE`, `PROPERTY` or `PRICE`; the list is in display order within these groups |
| `filters[].type` | `TEXT`, `INTEGER`, `DECIMAL`, `BOOLEAN`, `ENUM` (one of `allowedValues`) or `ENUM_LIST` (one or more, comma-separated) |
| `filters[].unit` | `USD`, `SQFT`, `YEAR`, `DEGREES` or `null` |
| `filters[].min` / `max` | lowest / highest accepted value, both inclusive; `null` = not bounded |
| `filters[].maxLength` | longest accepted text (TEXT filters only) |
| `filters[].maxItems` | most values of an `ENUM_LIST` |
| `filters[].requires` | parameters that must be given with this one (`placeType` + `placeId`; the four box edges) |
| `filters[].example` | a value the search accepts |
| `ranges[]` | min/max pairs; either end may be given alone, and when both are given min must not exceed max |
| `sort.fields[].value` | accepted `sortBy` values (case-sensitive); `direction` accepts `asc`/`desc` in any case |
| `paging` | `page` starts at 0; `size` defaults to 20 and may be at most 100 |

## The filters

| Group | Parameters |
|---|---|
| PLACE | `state`, `countyId`, `city`, `zip`, `address`, `neighborhood`, `placeType` + `placeId` (a place picked in the map search), `minLon`/`minLat`/`maxLon`/`maxLat` (a map box) |
| PROPERTY | `propertyType`, `dorCode`, `minBedrooms`/`maxBedrooms`, `minBathrooms`/`maxBathrooms`, `minLivingAreaSqft`/`maxLivingAreaSqft`, `minYearBuilt`/`maxYearBuilt`, `minLotSize`/`maxLotSize` |
| PRICE | `minPrice`/`maxPrice` (ZentraValue), `minListPrice`/`maxListPrice` (asking price), `listingStatus`, `priceReduced` |

Ranges: bedrooms, bathrooms, living area, year built, lot size, ZentraValue and asking price.
Sort fields: `id`, `bedrooms`, `bathrooms`, `livingAreaSqft`, `lotSize`, `yearBuilt`.

## Notes

The answer's `notes` and the filter descriptions state the rules that are easy to get wrong:

- **ZentraValue is not the asking price.** `minPrice`/`maxPrice` filter by the platform's estimate (only properties
  with a supported or limited estimate match). `minListPrice`/`maxListPrice`, `listingStatus` and `priceReduced`
  filter by the seller's current listing; a property without a current listing never matches them.
- **`priceReduced`**: `true` keeps only properties whose current listing asks less than its first known asking price
  (a recorded reduction). `false` or left out applies **no** filter: `false` does not mean "not reduced", so
  properties whose reduction is unknown are never dropped or kept by it.
- **Missing values**: a property without a value for a range (for example no year built) never matches that range.
  In a sort, properties without a value come last in both directions; equal values are ordered by id in the same
  direction.
- **Coverage**: a supported filter does not mean every area has data for it. Characteristics, estimates and listings
  are not available for every property, county or state, so a filter can leave few or no results.
- An invalid value is answered with `400` and a message naming the parameter.

## How it stays in step with the search

The catalogue is not a second set of rules: it is built from the search's own.

| Part | Comes from |
|---|---|
| Parameter names | the fields of `PropertySearchRequest` (the service refuses to start if it names a field that does not exist) |
| `min`, `max`, `maxLength`, `maxItems` | the validation annotations of those fields (`@DecimalMin`, `@Min`, `@Max`, `@Positive`, `@Size`), read when the application starts |
| `sortBy` values, directions, defaults | `PropertySearchOptions.SORT_FIELDS`, `DIRECTIONS`, `DEFAULT_SORT_BY`, `DEFAULT_DIRECTION` |
| `listingStatus` values | `PropertySearchOptions.LISTING_STATUSES` |
| Page sizes | `PropertySearchOptions.DEFAULT_PAGE_SIZE`, `MAX_PAGE_SIZE` |
| `placeType` values and `placeId` formats | `PlaceType` |
| Labels, groups, units, examples, descriptions | written in `PropertySearchMetadataServiceImpl` |

`PropertySearchOptions` (new in SCRUM-262) holds the sort fields, listing statuses and page sizes that were written
separately in the search validation, the search query and the request before. All three now read them from there;
the accepted values and error messages are unchanged, so saved searches and alerts replay as before.

### Adding a filter

1. Add the field and its validation annotations to `PropertySearchRequest` and the rule to the search.
2. Add one line for it in `PropertySearchMetadataServiceImpl.filters()` (label, group, type, unit, example,
   description), and a `ranges()` line for a min/max pair.

`PropertySearchMetadataServiceImplTest.everySearchParameterIsAdvertisedAndNothingElse` fails until step 2 is done,
so a new search parameter cannot be left out of the catalogue.

## Files

| File | Role |
|---|---|
| `controller/PropertyController.java` | `GET /api/properties/search/metadata` |
| `service/PropertySearchMetadataService.java`, `service/impl/PropertySearchMetadataServiceImpl.java` | builds the catalogue |
| `dto/PropertySearchMetadataDTO.java`, `SearchFilterDTO`, `SearchRangeDTO`, `SearchSortDTO`, `SearchSortOptionDTO`, `SearchPagingDTO` | the answer |
| `enums/SearchFilterType.java` | filter value types |
| `util/PropertySearchOptions.java` | sort fields, listing statuses and page sizes shared by search, validation and catalogue |
| `enums/PlaceType.java` | `idFormat()` added for the `placeId` description |
| `config/SecurityConfig.java` | the path is a guest read |

## Tests

| Test | Checks |
|---|---|
| `PropertySearchMetadataServiceImplTest` | every request field is advertised and nothing else; every example, allowed value, bound, range, sort field and direction run through the real `PropertySearchValidationServiceImpl` (accepted at the bound, refused one step past it); min = max accepted, min > max refused; ZentraValue and asking price separate; paired parameters; page sizes; the answer identical on every build and free of internal field names |
| `PropertySearchMetadataControllerTest` | the endpoint answers 200 with the JSON shape, the same twice |
| `SecurityPolicyTest` (guest routes) | answers without a token and with a signed-in token; a bad token is refused |
| existing search, saved-search and alert tests | unchanged behaviour after moving the shared options |

Manual checks: [postman/SCRUM-262-search-metadata.postman_collection.json](postman/SCRUM-262-search-metadata.postman_collection.json)
(7 requests: guest and signed-in catalogue, every sort option and the example values accepted by the real search,
the largest page size accepted and one more refused, an internal sort name refused).
