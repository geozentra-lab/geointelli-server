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

## Not covered

The limit helps when the first 10,000 matches come early in ID order. When they don't, the count still reads most of
the table, as before:

- **A state whose properties were imported last** (for example Arizona, after Florida): the primary key holds the
  Florida rows first. The page query of such a state walks them too, so it stays slow either way. A county of that
  state is fast.
- **A rare combination of filters** (for example 20+ bedrooms in a whole state) still reads every candidate.
- **Sorting a whole state by bedrooms, area, lot size or year built** sorts every match.

These need their own change (for example, indexes or narrower defaults): SCRUM-225.

## Code

- `PropertySearchServiceImpl.countMatches`: `select count(id) from (select p.id ... where <filters> order by p.id
  fetch first n rows only)`. The same predicates as the page query, so the total and the page always agree.
- `PropertySearchResponse.totalElementsExact`.
- `PropertySearchServiceImpl.inCounties` and `PlaceSearchReader.countyIdsOfState` (SCRUM-227).
- Tests: `PropertySearchCountDatabaseTest` (opt-in, local PostgreSQL + PostGIS); `AlertPropertyScanTest` (H2, runs in
  CI) checks that a state filters on `properties.county_id`.
- Postman: `docs/postman/SCRUM-223-property-search-total.postman_collection.json`.
