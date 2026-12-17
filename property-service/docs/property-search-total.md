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

The order of the page doesn't change: above 10,000 matches an id-sorted page still walks the primary key, below it
the matches are sorted.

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

A whole state with more than one county, and nothing narrower (no `countyId`, no picked county, city, ZIP code area or
neighborhood, no map area), is now searched **county by county**:

- **Page:** each county reads its own matches in the requested order, through an index that starts with
  `county_id`, and the counties are merged until the page is complete. A county is read in batches (50 rows, then
  twice as many each time) and never past the end of the page, so page 10 of Arizona reads at most 220 rows per county.
  The cards of the page are then loaded by ID.
- **Total:** counted county by county with SCRUM-223's limit: each county counts no further than what is left of
  the limit, and counting stops once it is reached, so a broad state usually asks its first county only. The rules of
  `totalElements` and `totalElementsExact` don't change.
- A state given both as `state` and as a picked place searches their common counties. A state with one county keeps
  the single query of SCRUM-227 (filtered on `properties.county_id`).

The indexes come from `V71__add_property_search_county_sort_indexes.sql`, one per sortable value:
`(county_id, value, id)` for `bedroom_count`, `bathroom_count`, `building_heated_area`, `lot_size` and the year built
(as the search reads it: a 4-digit year other than 0000, else no value). The ID order uses the existing
`idx_backfill_properties_county_id (county_id, id)`. The bedrooms index also serves `minBedrooms`/`maxBedrooms`.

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
that owns `properties`, outside working hours. Each index is about 0.6 GB for 14.1 million properties (about 3 GB for
the five), plus temporary sort space while it is built; check the free storage first. If a build is interrupted, the
index is left INVALID: drop it with `DROP INDEX CONCURRENTLY` and run its statement again. Until the indexes exist the
search still works, but a whole-state sort sorts each county instead of reading it in order.

## Not covered

- **A rare filter other than bedrooms** (for example a city name over a whole state, `state=FL&city=miami`, about 10 s)
  still reads every candidate of each county. Picking the city as a place (`placeType=CITY`) uses its outline instead.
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
  totals, and the plan of each county's query (it must read a V71 index, without a sort).
- Postman: `docs/postman/SCRUM-223-property-search-total.postman_collection.json`;
  `docs/postman/SCRUM-225-whole-state-search.postman_collection.json` (states imported after Florida, every sort in
  both directions, rare filters, the picked state, invalid input and empty results).
