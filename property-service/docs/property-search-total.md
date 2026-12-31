# Property search: limited total (SCRUM-223)

`GET /api/properties/search` (and the saved-search results, which run the same search) stops counting matches
once it knows there are more than it needs. Before, every search counted every match exactly.

## Why

Explore opens on Florida: `state=FL&page=0&size=20&sortBy=id&direction=asc`. The page of 20 properties was fast,
but the exact count of all 11,088,058 Florida properties read the whole `properties` table (2.8 GB). On RDS
(db.t4g.small) that took about 23 s, and the frontend gives a read 12 s, retries once, then says "Request timed out".

Measured on RDS, Dec 14, 2026 (the database was also under heavy disk load from other work that day):

| Query | Before | After |
|---|---|---|
| Count for `state=FL` | about 23 s (exact count, 11,088,058) | 1.6 s from disk, 0.2 s cached (stops at 10,001) |
| Count for `countyId=31&minBedrooms=3` | about 22 s | 0.6 s |
| Page of 20 for `state=FL`, ordered by id | 0.2 to 0.6 s | unchanged |

## What the response says

| Field | Meaning |
|---|---|
| `totalElements` | Number of matches. A lower bound when `totalElementsExact` is false. |
| `totalElementsExact` | New. False when the search has more matches than it counted. |
| `totalPages`, `last` | Computed from `totalElements` as before, so when the total isn't exact the next page is always offered. |

The search counts at most **10,000** matches, or up to the end of the requested page when that lies further
(`page * size + size`), plus one more to know whether there are more:

- **10,000 matches or fewer:** exact total, `totalElementsExact: true`, same as before.
- **More:** `totalElements` is the limit + 1 (10,001 on the first pages) and `totalElementsExact: false`. Clients
  show it as "more than 10,000".
- **Paging past 10,000:** the limit follows the page, so page 500 of 20 counts up to 10,021. Once a page reaches the
  last match, the total is exact again.

Old clients keep working: they show the lower bound (10,001) as if it were the total, and paging still works.

The limited count doesn't change how a page is read: above 10,000 matches an id-sorted page still walks the primary
key, below it the matches are sorted. Only the order of equal values in a descending sort changed later, with the
search county by county: see "Order of a sorted page" below.

## Why in ID order

The count reads the matches in ID order, as the page does. Without an order, the database scans the table from
wherever another scan of `properties` currently is (PostgreSQL lets a new scan join a running one). When that point
lies past the Florida rows, the count reads the rest of the table first: on RDS the same unordered count took 0.4 s
on one run and more than 60 s on another. In ID order it starts from the first match: through the primary key for a
state, through the `(county_id, id)` index for a county.

## A state filters by its counties (SCRUM-227)

After SCRUM-223 was deployed, Florida still took 21 s on the live site. The count filtered by state through the
joins `properties -> counties -> states`, and PostgreSQL estimated the share of a state from its number of counties:
Florida, 67 of 3,144 counties, was taken for 2% of the properties instead of 95%. With that estimate the count read the
whole table in parallel and sorted it, instead of walking the primary key and stopping at 10,001.

A state (the `state` parameter, or a picked place of type STATE) is now looked up as the ids of its counties, and the
filter is `properties.county_id IN (...)` on the column itself, so the estimate comes from that column's statistics.
Not through the joined `counties` row: PostgreSQL carries a single value across a join, not a list. A state without
counties matches nothing.

Measured on RDS (db.t4g.small), Dec 15, 2026:

| Query | Through the states join | On `county_id` |
|---|---|---|
| Count for `state=FL` | 21 to 22 s (reads and sorts the whole table) | 47 ms in the database, 0.25 s in all |
| Plan of the page of 20, and of the cached (generic) count | | Primary key in ID order (as for the count) |

Arizona is not helped: its count now walks the Florida rows in the primary key (37 s), where it scanned the whole
table before (the live Arizona search took 50 s). See below.

## A state searched county by county (SCRUM-225)

Three kinds of whole-state search still read most of `properties` after SCRUM-223 and SCRUM-227, and could take longer
than the frontend's 12 s:

- **A state imported after Florida** (Arizona, Connecticut): the primary key holds Florida's rows first, so both the
  count and the page (in ID order) walked through them. Arizona: 37 s for the count on RDS, 50 s on the live site.
- **A rare filter**, for example `state=FL&minBedrooms=20`: every candidate row was read.
- **A sort by bedrooms, bathrooms, living area, lot size or year built**: every match of the state was joined with its
  address and sorted (11 million rows for Florida) before the first page came back.

A whole state with more than one county is now searched **county by county**:

- **Page:** each county reads its own matches in the requested order, through an index that starts with
  `county_id`, and the counties are merged until the page is complete. A county is read in batches (50 rows, then
  twice as many each time) and never past the end of the page, so page 10 of Arizona reads at most 220 rows per county.
  The cards of the page are then loaded by ID.
- **Total:** counted county by county with SCRUM-223's limit: each county counts no further than the limit, and
  counting stops once the sum reaches it, so a broad state usually asks its first county only. The sum is capped at the
  limit, so `totalElements` and `totalElementsExact` are exactly those of one count over the whole state. Each county
  gets the whole limit, not what is left of it: asked for a few rows (`fetch first 1 rows` once an earlier county
  returned 10,000), PostgreSQL picks a plan that pays only when matches come early, and reads a county without any to
  its end.
- A state given both as `state` and as a picked place searches their common counties.

The single query of SCRUM-227 (filtered on `properties.county_id`) is kept when the search is narrower than a state,
or when going county by county does not pay:

| Request | Why one query |
|---|---|
| `countyId`, a picked county, city, ZIP code area or neighborhood, or a map area (`minLon`, ...) | Not a whole state. |
| A typed `city`, `zip`, `address` or `neighborhood` | See below. |
| A page that starts past 10,000 (`page * size > 10000`) | See below. |
| A state with a single county | Nothing to merge. |

**Typed places.** `city`, `zip` and `address` filter on `addresses`, `neighborhood` on `properties.neighborhood` or
its description. Their matches lie in one or a few counties and are found through indexes of their own over the whole
table (V27), which the single query reads once. County by county, every county repeated that lookup, and a county
without matches could be read whole: PostgreSQL expects the matches spread over all counties, so when a county is
asked for a few rows it walks them in ID order, and for a filter on `addresses` it joins them with the whole
addresses index in property order. Measured on a local test copy (Florida first with 390,000 properties in 67
counties, then Arizona with 60,000 in 15 and Texas with 25,000 in 254), first and second run:

| Search, page 0 of 20 | County by county | One query (now) |
|---|---|---|
| `state=FL&city=miami` | 16 to 30 s, 135 queries | 0.4 to 0.8 s, 2 queries |
| `state=FL&address=12345 main` | 7 to 8 s | 0.1 s |
| `state=FL&neighborhood=brickell` | 0.7 to 1.9 s | 0.15 to 0.2 s |
| `state=FL&zip=33100` | 1 s | 0.03 to 0.25 s |
| `state=TX&zip=33100` | 2 s, 509 queries | 0.06 s |

**Deep pages.** Merging a page reads at least as many rows as the end of the page, in batches from every county, and
holds them in memory: on the test copy, page 3,000 of 100 in Florida took 310 to 483 queries and 67 to 100 MB per
request, for a search that guests can run too. The last page offered by the capped total (10,001) starts at 10,000 at
most (page 500 of 20, page 100 of 100), so it is still merged county by county and jumping to it stays fast. A page
that starts past 10,000 keeps the single query: 2 queries and no rows held, but as slow as before the search county by
county (3 to 7.5 s for page 3,000 of 100 on the test copy, where a sort reads the whole state; a state imported after
Florida walks Florida's rows again). Its count follows the page, as before (see "What the response says").

The indexes come from `V71__add_property_search_county_sort_indexes.sql`, one per sortable value:
`(county_id, value, id)` for `bedroom_count`, `bathroom_count`, `building_heated_area`, `lot_size` and the year built
(as the search reads it: a 4-digit year other than 0000, else no value). The bedrooms index also serves
`minBedrooms`/`maxBedrooms`. The ID order uses `idx_backfill_properties_county_id (county_id, id)`: it already exists
on RDS under that name, but no earlier migration created it, so V71 creates it first with `IF NOT EXISTS`, which does
nothing on RDS.

### Order of a sorted page

The order is the same in both searches (one query, or county by county):

| | Before | Now |
|---|---|---|
| Properties without the value | last | last (unchanged) |
| Equal values, ascending | by ID, ascending | unchanged |
| Equal values, descending | by ID, ascending | **by ID, descending** |

Equal values follow the direction of the sort so that each county's index can be read backwards for a descending
sort; otherwise every descending sort would need a second index. Properties without the value are read as a second
part of each county, after the others.

### Year built and its index

The year sort uses the expression `CASE WHEN character_length(btrim(year_built)) = 4 AND
regexp_replace(btrim(year_built), '^[0-9]{4}$', '') = '' AND btrim(year_built) <> '0000' THEN btrim(year_built) ELSE NULL
END`. PostgreSQL uses an index on an expression only for the very same expression, so the search writes every constant
of it as a literal (a bound parameter would not match) and `idx_properties_county_year_built_id` repeats it word for
word. Change both together, or the year sort falls back to sorting each county.

### Applying V71 on RDS

`CREATE INDEX CONCURRENTLY` cannot run in a transaction: run the file with `psql -f` (never `-1`), with the account
that owns `properties`, outside working hours. Each new index is about 0.6 GB for 14.1 million properties (about 3 GB
for the five; the `(county_id, id)` index, 539 MB, already exists there), plus temporary sort space while it is built;
check the free storage first. If a build is interrupted, the index is left INVALID: drop it with
`DROP INDEX CONCURRENTLY` and run its statement again. Until the indexes exist the search still works, but a
whole-state sort sorts each county instead of reading it in order.

## Price filter (SCRUM-246)

`minPrice` and `maxPrice` (USD, inclusive, 0 or more) keep the properties whose **shown ZentraValue** lies in the
range. The shown ZentraValue is the stored estimate of `property_value_predictions` with `valuation_status`
`supported` or `limited` and a `predicted_price`, the same rule as `GET /api/properties/id/{id}/valuation`:

| Stored estimate | Matches a price filter |
|---|---|
| `supported` or `limited`, price in the range | yes |
| `unsupported` | never (the valuation page shows no value) |
| no status (`NULL`) or no price | never |
| no estimate at all | never |

Without `minPrice` and `maxPrice` the search is unchanged. The total and the page use the same filters, so SCRUM-223's
rules for `totalElements` and `totalElementsExact` hold. Saved searches accept both fields too (`SavedSearchFilters`
extends the search request).

```
GET /api/properties/search?state=FL&minPrice=300000&maxPrice=500000
GET /api/properties/search?countyId=1&maxPrice=450000&sortBy=id&direction=desc
```

**Errors (400):** a negative value (`minPrice: ...` or `maxPrice: ...`, the validation message in the server's
language), `minPrice` above `maxPrice`
(`Invalid price range: require 0 <= minimum <= maximum`), or a value that is not a number.

**One query, not county by county.** A price search over a whole state runs as a single query
(`PropertySearchServiceImpl.filtersByPrice`), like a typed city or ZIP code. PostgreSQL starts from
`property_value_predictions`, far smaller than `properties` (400,896 rows and 69 MB against 13.5 million on RDS), and
then looks up the matching properties by ID. County by county, every county read that table again. Measured on RDS
(read-only, 22 Dec 2026), count + page 0:

| Search | County by county | One query |
|---|---|---|
| `state=FL`, 300,000 to 500,000 | 31 s | 1.6 s + 2.2 s |
| `state=FL`, 20,000,000 or more | 32 s | 0.3 s + 0.2 s |
| `state=AZ`, 300,000 to 500,000 | 8 s | 0.4 s + 0.9 s |
| `state=AZ`, 20,000,000 or more | 3 s | 0.3 s + 0.3 s |
| `state=FL`, 300,000 to 500,000, sorted by bedrooms | | 1.1 s |

The slowest case reads every estimate once through `ux_property_value_predictions_property_id`, so it is bounded by
the size of `property_value_predictions`, not of `properties`. If that table grows a lot, an index on
`(valuation_status, predicted_price)` would let PostgreSQL read only the estimates in the range (about 15 MB today);
it is not created here.

**To measure again.** These times were taken while no estimate had a `valuation_status` (see below), so no property
matched: they show the cost of reading the estimates, not of reading and sorting many matching properties. Measure
again once estimates have a status, at least a wide range over a whole state sorted by another field than `id`
(`state=FL&minPrice=0&sortBy=bedrooms`) and a state imported after Florida (`state=AZ&minPrice=0`), before the
frontend offers the filter.

**RDS data on 22 Dec 2026.** All 400,896 estimates on RDS have no `valuation_status` (the newest was written on
21 Jul 2026, before V31 added the column), so the valuation page shows none of them and every price search returns no
property. The filter finds properties once estimates are published again with a status; the rule is not widened to
`NULL`, which would show prices the valuation page hides.

## Listing filters (SCRUM-123)

Three filters read the **current listing** of a property, the one `GET /api/properties/id/{id}/listings` shows
(docs/property-listings.md): among the listings of an authorized source linked to the property (link status `MATCHED`,
not a record of a home never listed at the source), the latest `listed_at`, then the latest `source_updated_at`, then
the highest id. A missing date comes after every known one. Only that listing is tested: an older listing of the same
property never makes it match.

| Filter | Keeps the properties whose current listing... |
|---|---|
| `minListPrice`, `maxListPrice` (USD, inclusive, 0 or more) | asks a price in the range. A listing without an asking price never matches. |
| `listingStatus` (comma-separated, any letter case) | has one of the statuses: `FOR_SALE`, `PENDING`, `SOLD`, `OFF_MARKET`, `OTHER`. |
| `priceReduced=true` | asks less than its **first known asking price**. `false` or absent: no filter. |

**Price reduced.** The first known asking price is the price of the listing's first observation that has one
(`listing_observations`, V72). Only the same listing counts, never an older listing of the property. Example:

| Observed asking prices of the current listing | Price now | Reduced |
|---|---|---|
| 400,000, then 350,000 | 350,000 | yes |
| 400,000, then 380,000, then 390,000 | 390,000 | yes (below 400,000) |
| 480,000, then 520,000, then 500,000 | 500,000 | no (above 480,000) |
| none, then 310,000, then 299,999.99 | 299,999.99 | yes (the first price is 310,000) |
| a single price, or none | | no |

The history starts when V72 was applied: a listing imported before then starts with the price it had at that time.

**Properties without a listing** never match a listing filter. Without any listing filter the search is unchanged.

**No duplicates, stable pages.** The filter is `properties.id IN (property IDs of the matching current listings)`, so
a property is returned once however many listings it has, the total and the page use the same filters, and the order
(and so the pagination) is the one of the search without the filter. Like the price filter, a whole state filtered by
listing runs as one query, not county by county (`PropertySearchServiceImpl.filtersByListing`): PostgreSQL can start
from the listing tables, far smaller than `properties`.

**Combining.** The listing filters combine with each other and with every other filter (state, county, picked place,
map area, characteristics, ZentraValue price). Saved searches and alerts accept them too (`SavedSearchFilters` extends
the search request).

```
GET /api/properties/search?state=FL&listingStatus=FOR_SALE,PENDING
GET /api/properties/search?countyId=1&listingStatus=FOR_SALE&minListPrice=300000&maxListPrice=500000
GET /api/properties/search?state=FL&priceReduced=true&sortBy=bedrooms&direction=desc
```

**Errors (400):** a negative price (`minListPrice: ...` or `maxListPrice: ...`), `minListPrice` above `maxListPrice`
(`Invalid listing price range: require 0 <= minimum <= maximum`), an unknown status or `FOR_RENT` (never stored:
`listingStatus must be FOR_SALE, PENDING, SOLD, OFF_MARKET or OTHER`), more than 5 statuses, or a value that is not a
number or a boolean.

**Ownership.** The search is open to guests and returns no private data, so there is no ownership check.

**Listing tables not applied (503).** The search reads the listing tables through read-only views
(`@Subselect`), which Hibernate does not check when the application starts, so property-service starts where V66, V70
or V72 is not applied yet. A listing filter then answers 503 `Listing data is not available on this server yet`, like
the listings page: V66 and V70 are needed by every listing filter, V72 by `priceReduced`. A search without a listing
filter never reads these tables. An alert with a listing filter gets the same error instead of finding nothing.

**Speed.** The current listing of every property is found in one pass over the links (`SearchCurrentListing`,
`DISTINCT ON`) instead of being looked up listing by listing. Measured on a throwaway PostgreSQL 16 with 600,000
properties, 60,000 listings (52,800 linked) and 150,000 observations, best of five runs on a busy machine (compare the
numbers, do not quote them):

| Search | Looked up listing by listing | One pass |
|---|---|---|
| Whole state, `listingStatus=FOR_SALE`: the count | 909 ms | 384 ms |
| Whole state, `listingStatus=FOR_SALE`: a batch of 1,000 IDs (alerts) | 827 ms | 272 ms |
| One county, `minListPrice=300000&maxListPrice=500000`: the count | 464 ms | 304 ms |
| Whole state, `priceReduced=true`: the count | 1,981 ms | 1,477 ms |

Every listing filter reads all linked listings once, so the time grows with the number of listings, not with the
area searched, and `priceReduced` also reads the first observation of each current listing. Not measured on RDS:
measure a whole state with `listingStatus=FOR_SALE` and with `priceReduced=true` before the frontend offers the
filters.

**Code:** `PropertySearchServiceImpl.currentListingMatches`, `firstAskingPrice`, `requireListingTables`; read-only
views `SearchCurrentListing` and `SearchListingObservation`; validation in `PropertySearchValidationServiceImpl`. Tests:
`PropertySearchListingFilterTest` and `PropertySearchListingTablesMissingTest` (H2), `SearchListingViewsSchemaTest`
(startup without the listing tables) and `PropertySearchValidationServiceImplTest`.
Postman: `docs/postman/SCRUM-123-listing-search-filters.postman_collection.json`.

## Amenity filters (SCRUM-124)

Five filters read the **extra features** the county property appraiser publishes for a property (`extra_features`,
free text such as `POOL - RESIDENTIAL` or `GARAGE 2 VEHICLE`). They are the only amenity data in the database: no table
or listing field holds amenities with data behind it (checked on RDS, December 2026).

| Filter | Counts (description in upper case contains) | Does not count | Counties showing it / publishing it on RDS |
|---|---|---|---|
| `hasPool` | `POOL`, except as the end of `WHIRLPOOL`: `SWIMMING POOL`, `SWPOOL`, `IGPOOL`, `POOL DECK`, `A/C-POOL HEATERS` | `WHIRLPOOL` alone | 55 / 53 |
| `hasSpa` | the word `SPA` or `SPAS`, `JACUZZI`, `HOT TUB`, `WHIRLPOOL` | `PARKING SPACE`, `WHIRLPOOL BATH TUB`, `WHIRLPOOL TUB` | 51 / 41 |
| `hasGarage` | `GARAGE` (attached, detached, finished...) | `PARKING GARAGE` (structure of a commercial building) | 51 / 42 |
| `hasFireplace` | `FIREPLACE`, `FIREPL`, `FIRE PLACE`... | `NON-FUNCTIONING` | 35 / 26 |
| `hasDock` | `DOCK`, `BOAT LIFT`, `BOAT SLIP`, `BOAT HOUSE`, `BOATHOUSE`... | `LOADING DOCK`, `DOCK LEVELER` | 51 / 40 |

56 counties on RDS have extra features with a description (25.3 million feature rows, December 2026). "Publishing"
uses the rule below, counted over all roll years. The rules were chosen from the 3,270 distinct descriptions on RDS
that mention one of these words (`Amenity`, one enum constant per filter, with the look-alikes in `AmenityTest`). Each
county has its own vocabulary, so a new county may need a new spelling: add it to `Amenity` and a case to
`AmenityTest`; the next rebuild applies it.

### The amenity index (migration V78)

The search does not read `extra_features`: it reads two tables filled from it.

| Table | Rows | Content |
|---|---|---|
| `property_amenities` | about 4.9 million | one row per property and amenity it has (`property_id`, `amenity`, `roll_year`); index on `(amenity, property_id)` |
| `county_amenity_coverage` | about 250 | per county and amenity shown there: `properties_showing`, `properties_with_features` (properties with any described feature) |

**Latest roll year only.** Several counties keep the features of several roll years (8 counties on RDS; 410,377 of the
582,589 properties of county 31). Only the features of a property's latest roll year count, so a pool removed years
ago no longer shows. A property whose features have no roll year uses all of them.

**Filling.** `JdbcAmenityIndexReader.rebuild` empties both tables and fills them again in one transaction, so searches
keep the previous rows until it commits (the same query, counting only, took 3 min 11 s on RDS). It runs:

| When | How |
|---|---|
| two minutes after the application starts, while the index is empty | `AmenityIndexScheduler` (`search.amenities.refresh.*`) |
| when an admin asks for it, after importing or updating a county's extra features | `POST /api/admin/amenity-index/refresh` |

The admin endpoint answers **202** at once and the rebuild runs in the background (it takes minutes, longer than
CloudFront waits); **409** when a rebuild is already running on the server or V78 is not applied.
`GET /api/admin/amenity-index/status` shows it:

```json
{
  "running": false,
  "lastStartedAt": "2026-12-31T09:00:00Z",
  "lastFinishedAt": "2026-12-31T09:05:12Z",
  "lastOutcome": "SUCCESS",
  "properties": { "POOL": 1829640, "SPA": 371159, "GARAGE": 1843453, "FIREPLACE": 648805, "DOCK": 228393 },
  "lastError": null
}
```

`lastOutcome` is SUCCESS, SKIPPED (another server held the rebuild lock) or FAILED (with `lastError`; the previous
rows stay). Each server keeps its own status since it started. One rebuild at a time per server, and an advisory lock
keeps two servers from rebuilding at once: the second one skips. A search never starts a rebuild. A county imported
since the last rebuild is found from the next one.

### true, false and unknown

**Unknown is not false.** A county **publishes** an amenity when at least 1 % of its properties with described
features show it (`search.amenities.min-county-share`, default `0.01`). One stray line does not make a county
trusted: county 31 has one garage among 582,589 properties, county 38 four pools among 222,332.

| Filter value | Keeps |
|---|---|
| `true` | the properties with a row of the amenity, in any county |
| `false` | the properties **of a county that publishes the amenity** without a row of it |
| absent | every property (no filter) |

Example: in a county that publishes pools, a home with a `POOL` feature matches `hasPool=true` and a home without one
matches `hasPool=false`. In a county that shows pools too rarely, or never, nothing is known about the others: they
match neither.

**Before the index is built** (V78 not applied, or the first fill not finished), every amenity filter answers **503**
`Amenity data is being prepared on this server; try again later`. A search without one is not affected.

**No duplicates, stable pages.** Each filter is `EXISTS` (or `NOT EXISTS`) on the property's row in
`property_amenities`, one row per property and amenity, so a property is returned once, and the order and pagination
are those of the search without the filter. A whole state is still searched county by county, without the counties
that a filter leaves out (`publishingAll`): for `true` those where no property has the amenity, for `false` those not
publishing it; when one county is left the search is a single query. The county coverage is read from the database at
most once a minute.

**Combining.** The five filters combine with each other and with every other filter. Saved searches and alerts accept
them too (`SavedSearchFilters` extends the search request).

```
GET /api/properties/search?countyId=33&hasPool=true
GET /api/properties/search?state=FL&hasPool=true&hasGarage=true
GET /api/properties/search?state=FL&hasDock=true&hasFireplace=false
```

**Errors (400):** a value that is not a boolean (`hasPool: invalid value`).

**Ownership.** The search is open to guests and returns no private data, so there is no ownership check.

**Not offered, no data supports them** (SCRUM-124 asks for filters only where source evidence exists):

| Filter | Why not |
|---|---|
| New construction | `listings.flag_new_construction` exists but RDS holds no listing. `minYearBuilt` already finds recent homes from the county's year built. |
| Distress (foreclosure, short sale, tax lien...) | No table or column holds it. |
| HOA | `listings.hoa_fee_monthly` exists but RDS holds no listing. No HOA filter without HOA data. |

**Code:** `Amenity` (the rules); migration `V78__add_property_amenities.sql`; `PropertyAmenity` (read-only view of
`property_amenities`); `AmenityIndexReader` and `JdbcAmenityIndexReader` (the SQL); `AmenityIndexService` and
`AmenityIndexServiceImpl` (rebuild, status, county coverage and the 1 % rule); `AmenityIndexScheduler`;
`AdminAmenityIndexController` and `AmenityIndexStatusDTO`;
`PropertySearchServiceImpl.amenities`, `amenityRow`, `countiesFor`, `publishingAll`, `requireAmenityIndex`. Tests:
`AmenityTest` (the rules on RDS descriptions), `JdbcAmenityIndexReaderTest` (H2: rules, latest roll year, county
counts), `AmenityIndexServiceImplTest` (fake reader: 1 % rule, background rebuild, status, failures),
`PropertySearchAmenityFilterTest` (H2: fill then search), `PropertyControllerTest`, `AdminAmenityIndexControllerTest`
and `SecurityPolicyTest` (admin only).
Postman: `docs/postman/SCRUM-124-amenity-search-filters.postman_collection.json`.

## Not covered

- **A rare filter without a county index** (for example a rare property type over a whole state) still reads every
  candidate of each county.
- **A typed city, ZIP code, address or neighborhood** keeps the single query: as fast as before the search county by
  county, and no faster. Picking the place instead (`placeType=CITY`, `ZIP` or `NEIGHBORHOOD`) filters by its outline.
- **A page that starts past 10,000** keeps the single query too: a whole-state sort that deep still sorts the state, and
  a state imported after Florida still walks Florida's rows, as before.
- **A state with a very large number of counties** sends one small query per county for a page (Florida: 67). Each
  reads an index range; together they take far less than one whole-state sort.

## Code

- `PropertySearchServiceImpl.countMatches`: `select count(id) from (select p.id ... where <filters> order by p.id
  fetch first n rows only)`. The same predicates as the page query, so the total and the page always agree.
- `PropertySearchResponse.totalElementsExact`.
- `PropertySearchServiceImpl.inCounties` and `PlaceSearchReader.countyIdsOfState` (SCRUM-227).
- `PropertySearchServiceImpl.searchedCounties`, `countByCounty`, `pageByCounty` and `CountyRows` (SCRUM-225); indexes in
  `V71__add_property_search_county_sort_indexes.sql`.
- Tests: `PropertySearchCountDatabaseTest` (opt-in, local PostgreSQL + PostGIS); `AlertPropertyScanTest` (H2, runs in
  CI) checks that a state filters on `properties.county_id`; `PropertySearchByCountyDatabaseTest` (opt-in, SCRUM-225):
  two states imported one after the other, every sort in both directions compared with one plain query, rare filters,
  totals compared with one count over the whole state, the picked state, the plan of each county's query (it must read
  a V71 index, without a sort), and the cases that keep the single query (typed places, pages past 10,000).
- `PropertySearchServiceImpl.shownValueInRange` and `filtersByPrice` (SCRUM-246). Tests: `PropertySearchPriceFilterTest`
  (H2, runs in CI): only a supported or limited estimate with a price matches, both bounds inclusive, and a whole state
  filtered by price is counted with one query while the same state without it is counted county by county;
  `PropertySearchValidationServiceImplTest` and `PropertyControllerTest`: reversed, negative and non-numeric prices.
- Postman: `docs/postman/SCRUM-223-property-search-total.postman_collection.json`;
  `docs/postman/SCRUM-225-whole-state-search.postman_collection.json` (states imported after Florida, every sort in
  both directions, rare filters, the picked state, invalid input and empty results);
  `docs/postman/SCRUM-246-price-filter.postman_collection.json` (shown statuses only, edges, whole states, combined
  filters, invalid input).
