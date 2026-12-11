# Unified map search: one input for states, counties, cities, ZIP codes, neighborhoods and addresses (SCRUM-219)

One search box for the map, Zillow style: the user types `mia`, `33139`, `orange co`, `fl` or `1421 bri` and picks a
state, county, city, ZIP code area, neighborhood or one of our addresses. Picking a place fits the map to its box and
filters the property search by it (`placeType` + `placeId`); picking an address opens the property.

- `GET /api/search/suggest?q=`: the suggestions, places and addresses in two groups.
- `GET /api/properties/search?placeType=&placeId=` (and saved searches, alerts): the properties in the picked place.
- Migration V64: the place-name index `place_search_index` and the normalizing function `place_search_text`.

## Sources

The index is a table rebuilt by the application from the boundary tables, not a materialized view: a materialized
view cannot be created while one of its source tables is missing (V61 to V63 come with their own imports and may be
absent), and a refresh would need the owner's rights. A source table that does not exist is skipped.

| Type | Source (migration) | `id` | Searched as | Has data when |
|---|---|---|---|---|
| `STATE` | `states` (V56 outline) | state code, `FL` | name, and the code | one of its counties holds a property |
| `COUNTY` | `counties` (V58 outline), with a FIPS code | five-digit FIPS, `12086` | name, and the full name (`orange`, `orange county`) | a property has this `county_id` |
| `CITY` | `place_boundaries` (V61): cities, towns, villages, census designated places | seven-digit Census GEOID, `1245000` | name | a parcel's interior point lies in the outline |
| `ZIP` | `zcta_boundaries` (V62): Census ZIP code tabulation areas | ZIP code, `33139` | the code | same |
| `NEIGHBORHOOD` | `neighborhood_boundaries` (V63) | row id, `33` | name | same |

These ids are the ones the other endpoints take (county FIPS for the heatmap and the area summary, GEOID for the
cities layer). The parcel rule is the property filter's own rule (below), so a place shown with data never gives an
empty list. A state's or county's data are found once per rebuild by skipping along the properties' county index;
a probe per county would scan the whole table for every county without property (the properties are concentrated
in a few counties, so the planner expects an early hit).

### Labels

| Type | Label | Rule |
|---|---|---|
| State | `Florida` | name |
| County | `Orange County, FL`, `Orleans Parish, LA`, `Richmond city, VA`, `Carson City, NV`, `Juneau, AK`, `Capitol Planning Region, CT` | Census kind: a name already ending in ` County` or ` city` kept; Virginia FIPS 500 and up ` city`; other FIPS 500 and up ending in ` City` kept; Louisiana ` Parish`; Connecticut ` Planning Region`; Alaska and DC the name alone; else ` County` |
| City | `Miami, FL`, `Kendall (community), FL` | name and state; a census designated place (`CDP`) is marked `(community)`: it is not a city |
| ZIP | `33139 (Miami Beach, FL)`, `33034 (Florida City, FL)`, `33187 (Miami-Dade County, FL)`, `ZIP 33139, FL` | the place holding its interior point (a city before a community); when that point lies in no place, the place sharing the most area with the ZIP if it covers at least 10 % of the ZIP or has at least half of its own area in it; else the county holding the interior point; else `ZIP` and the state |
| Neighborhood | `Little Havana, Miami, FL` | name, municipality, state |

Each place also carries its state, its counties (five-digit FIPS) and its bounding box (`null` without an outline).

## Matching and ranking

`place_search_text` normalizes both the names and the input: lower case, accents removed (`Doña Ana` → `dona ana`),
apostrophes removed (`O'Brien` → `obrien`), `&` → `and`, every other character a space, and the words `st`, `ft`,
`mt` read `saint`, `fort`, `mount` (`Port St. Lucie` → `port saint lucie`, so `st petersburg` finds
`St. Petersburg`). Two pg_trgm GIN indexes (V26 extension), without fastupdate (see Performance), serve all the
matches.

A place matches when its normalized name (or the alternative: a state's code, a county's full name)

1. starts with the input (`mia` → Miami, Miami-Dade County, Miami Beach...),
2. or has a word starting with it (`beach` → Miami Beach),
3. or, for an input of 4 characters or more without digits, resembles it (`miama` → Miami; pg_trgm word similarity
   `<%`, threshold 0.6).

Order, best first:

1. **The shape of the input**: five digits put that ZIP code first, two letters that state (`fl` → Florida before
   `Flagler County`).
2. **Prefix, then word, then resemblance** (the three cases above).
3. **Places with our properties** (`hasData`), then places of a state with our properties: `orange` gives Orange
   County, FL before Orange County, CA.
4. Exact name, then the closest resemblance, then the larger place (area of the outline), then the label.

**Addresses** are searched only when the input starts with a house number followed by text (`1421 bri`): the
property's address on the house-number index, starting with the input or with a word similarity of 0.6 or more,
those starting with it first. They then come first (`firstGroup: ADDRESSES`). A text-only address search scans the
trigram index of half a million addresses for every keystroke and is left to the property search.

At most 8 places and 5 addresses.

## `GET /api/search/suggest?q=`

Any signed-in account (`401` without a valid token).

| Parameter | Rule |
|---|---|
| `q` | Required, 2 to 100 characters after trimming (spaces collapsed); otherwise `400` (`q is required`, `q must have at least 2 characters`, `q must have at most 100 characters`) |

```json
{ "query": "mia", "firstGroup": "PLACES",
  "places": [
    { "type": "COUNTY", "id": "12086", "name": "Miami-Dade", "label": "Miami-Dade County, FL", "state": "FL",
      "counties": ["12086"], "bbox": [-80.87, 25.14, -80.12, 25.98], "hasData": true },
    { "type": "CITY", "id": "1245000", "name": "Miami", "label": "Miami, FL", "state": "FL",
      "counties": ["12086"], "bbox": [-80.32, 25.71, -80.14, 25.86], "hasData": true },
    { "type": "CITY", "id": "1245060", "name": "Miami Gardens", "label": "Miami Gardens, FL", "state": "FL",
      "counties": ["12086"], "bbox": [-80.29, 25.91, -80.19, 25.97], "hasData": true },
    "... Miami Beach, Miami Lakes, Miami Shores, Miami Springs (FL), then Miami County, KS (hasData false)" ],
  "addresses": [] }
```

`addresses` holds `{ "propertyId": 167663, "label": "1421 BRICKELL AVE, Miami, FL 33131" }` items (`-0000` ZIP
suffixes dropped). `bbox` is `null` only for a state or county whose outline is not loaded. Before V64 is applied
`places` is empty and addresses still answer.

## Property search by place

`GET /api/properties/search` (and the filters of saved searches and alerts, which extend the same request) take
`placeType` and `placeId`, the `type` and `id` of a suggestion. Without them nothing changes.

| `placeType` | Filter |
|---|---|
| `STATE` | the property's state, as the `state` filter |
| `COUNTY` | the property's county, by its FIPS code |
| `CITY`, `ZIP`, `NEIGHBORHOOD` | a parcel of the property whose interior point (`ST_PointOnSurface`) lies in the outline: a parcel across a boundary belongs to one place only; a property without parcel never matches |

The outline is read once and bound as a geometry parameter; the parcels' spatial index finds the candidates. The type
is case-insensitive; the other filters, sorting and paging apply as before.

| Case | Answer |
|---|---|
| Only one of the two given | `400` `placeType and placeId must be given together` |
| Unknown type | `400` `placeType must be STATE, COUNTY, CITY, ZIP or NEIGHBORHOOD` |
| Malformed id | `400`, e.g. `placeId of a COUNTY must be a five-digit county FIPS code, e.g. 12086` |
| Unknown state, county, place, ZIP or neighborhood | `400`, e.g. `Unknown county: 99999`, `Unknown ZIP code area: 99999` |
| Boundaries of the type not loaded on this server | `400`, e.g. `No neighborhoods are loaded on this server` |
| Saved search or alert run whose place is no longer known | no match (the background run does not fail) |

## Refresh

`PlaceSearchIndexService.refresh()` empties and refills the index in one transaction of its own (about 30 s for the
whole country), under an advisory lock (concurrent rebuilds wait for each other; readers keep the previous rows until
the commit). It runs

- one minute after the application starts, so a freshly applied V64 fills without a manual step, then once a day so
  `hasData` follows the property imports (`search.places.refresh.enabled`, `PLACE_SEARCH_REFRESH_ENABLED`, default
  on; `initial-delay-millis` 60000, `delay-millis` 86400000);
- after each successful import of a `PLACES`, `ZCTA` or `NEIGHBORHOODS` reference data file (whatever the scheduler
  setting).

Without V64 nothing happens. A failed rebuild is logged and keeps the previous rows; it never fails the import.

## Performance

Measured on a local PostgreSQL 16 + PostGIS 3.5 with nationwide outlines: the Census 2024 places (32,612) and 2020
ZCTAs (33,791, cartographic 1:500k files), the 3,144 counties and 51 states of the dev database, 1,600 synthetic
neighborhoods over Miami-Dade (no real neighborhood file is loaded locally), and the Miami-Dade properties (582,589)
and parcels (590,895). Warm cache.

| Step | Time |
|---|---|
| Rebuild, whole index (71,198 rows, 60 MB with its indexes) | 28 to 30 s: states 0.1 s, counties 1.5 s, cities 9 to 10 s, ZIP areas 14 to 17 s, neighborhoods 0.8 s |
| Suggestions, typical names (`mia`, `miami`, `miama`, `orange`, `florida`, `st petersburg`, `san francisco`), straight after a rebuild | 4 to 12 ms median, at most 25 ms |
| Suggestions, two letters (`mi`, `fl`) | 4 to 16 ms median, at most 50 ms |
| Suggestions, ZIP code (`33139`, `331`) | 3 ms |
| Suggestions, address (`1421 bri`, `1395 brickell`) | 6 ms median, at most 30 ms |
| Property search, ZIP 33139 (3,045 properties): count / first page | 45 ms / 160 ms |
| Property search, Miami Beach (9,516) / city of Miami (66,741): count / first page | 0.25 s / 0.35 s; 0.7 to 0.9 s / 1.1 s |
| Property search, a county (582,589), by id | 0.2 to 0.3 s |

Three choices come from these measurements (the first version of the rebuild took 85 to 150 s and some suggestions
540 ms):

- **Counties with properties by a skip scan** of the properties' county index (5 ms), not a probe per county: with
  the properties in one county the planner reads the whole table for each of the 3,143 others (minutes; the plan of
  the dev database is the same).
- **Trigram indexes without fastupdate** (V64): after a rebuild the default GIN pending list holds every new entry
  until autovacuum and each search reads it, or the planner gives up the index (540 ms instead of 1 ms for `miami`).
  Inserting takes about 15 s longer instead.
- **ZIP labels joined from the places and counties** to the ZIP areas in their box, so each large outline is prepared
  once (3 s instead of 65 s), and the state's data flag computed with each row instead of a closing update of every
  row (20 s).

### ZIP areas whose interior point lies in no place

Naming such a ZIP after the county of its interior point misled where the ZIP is mostly park or farmland: 33034
(Florida City and Homestead, Miami-Dade) became `33034 (Monroe County, FL)`, its interior point falling in the
Everglades, and 33040 `33040 (Monroe County, FL)` instead of Key West. These ZIP areas now take the place sharing the
most area with them, when that place is a real part of the ZIP: at least 10 % of the ZIP, or at least half of the
place inside it (`MIN_SHARE_OF_ZIP`, `MIN_SHARE_OF_PLACE`). Checked against the dev database (2026-12-06, Florida and
Arizona): 653 of the 1,429 ZIP areas have their interior point in no place; 476 now take a place (33034 Florida City,
33040 Key West, 33142 Miami, 33055 Miami Gardens, 33122 Doral, 33030 Homestead), 115 keep their county because no place
covers enough of them (33187, 33194: a 2 % sliver of Richmond West would mislead), and 62 overlap no place at all. The
overlap is computed for those ZIP areas only: 0.7 s for Florida and Arizona. ZIP areas whose interior point lies in a
place keep that place: there, the largest overlap mostly swaps two neighbours of nearly equal share (Hialeah 42 %,
Miami Lakes 43 % of 33016), which is no better.

## Tests

| Test | Checks |
|---|---|
| `SearchSuggestionServiceImplTest` (reader mocked) | length rules before any query, spaces collapsed, ZIP and state shapes, typos only from 4 characters without digits, address shape (house number of at most 9 digits then text) and `firstGroup`, mapping with and without box, addresses only without the index, punctuation-only input |
| `SearchControllerTest` | JSON shape, `null` box, `400` without or with a too short `q` |
| `SearchSecurityTest` | real security chain: `401` without or with an invalid token, `200` for any account |
| `PlaceSearchIndexServiceImplTest` | no rebuild and no transaction without the table, a new committed transaction, a failure rolled back and swallowed by `refreshQuietly` |
| `ReferenceDataIngestionJobWorkerTest` | rebuild after successful places, ZCTA and neighborhood files only |
| `PropertySearchValidationServiceImplTest` | the place pair, its type and id format refused before the database |
| `PlaceSearchDatabaseTest` (opt-in, `ENVIRONMENTAL_TEST_DB_URL`, a `_test` database only) | V64 applied twice; rebuild counts and repeat; labels (Census county kinds, community, ZIP by place, county or state, neighborhood); `hasData` by county and by parcel interior point; `33139`, `fl`/`florida`, `1421 bri`, `orange` in Florida and California, the `miama` typo, ordering by data; outlines; without V61 to V63 or V64 |
| `PropertySearchPlaceFilterDatabaseTest` (opt-in, same rules) | the real JPA queries: ZIP, city and neighborhood by outline (a parcel across the edge counted by its interior point, no parcel no match), county and state, combined with other filters and paging, saved-search ids, no place no change |
