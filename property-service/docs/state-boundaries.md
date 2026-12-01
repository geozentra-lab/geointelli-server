# State and county boundaries, and the state filter (SCRUM-208)

Every US state (50 states + DC) and every county is stored with its FIPS code and its boundary, so a state or a
county can be drawn on a map, and the Explore endpoints accept a `state` filter. This prepares the platform for more
states than Florida.

## Data: four migrations

The application imports nothing: the boundaries are inserted by migrations, applied like the others, in order.

| Migration | Content |
|---|---|
| `V54__add_state_boundaries.sql` | `states.fips_code` (`CHAR(2)`, unique, two digits), `states.boundary` (`geometry(MultiPolygon, 4326)`, GiST index), `boundary_source`, `boundary_vintage` |
| `V55__insert_state_boundaries.sql` (6.5 MB) | The 51 states with their FIPS code and boundary |
| `V56__add_county_boundaries.sql` | `counties.boundary` (GiST index), `boundary_source`, `boundary_vintage`, index on `counties.state_id` (`counties.fips_code` exists since V42) |
| `V57__insert_county_boundaries.sql` (23.7 MB) | The 3,144 counties of the 50 states and DC with their FIPS code and boundary |

**Source.** US Census Bureau 2024 cartographic boundary files at 1:500,000, public domain:
`cb_2024_us_state_500k` and `cb_2024_us_county_500k` (https://www2.census.gov/geo/tiger/GENZ2024/shp/). The SQL
was generated once from those files (downloaded 2026-12-01, coordinates rounded to 6 decimals, about 0.1 m) and is
committed; the header of each file names its source. The files are in NAD83 (EPSG:4269) and are stored in WGS 84
(EPSG:4326) like every other geometry. Cartographic files follow the shoreline, like the outlines on common web
maps. The 1:20,000,000 files were tried first and were too coarse at county zoom (Citrus County: 19 points instead
of 526). Puerto Rico and the other territories are not included.

**Rules of the data migrations.**

- **Safe to re-run.** `IF NOT EXISTS` on every column and index; the inserts use `ON CONFLICT ... DO UPDATE` and
  only write a row whose values differ, so applying a file twice changes nothing (verified: 0 rows touched).
- **Existing rows keep their id.** States are matched by `code`, so Florida (V11) keeps its id; counties are matched
  by `fips_code`, so a county keeps its id **and its name**: imports find counties by name, so
  `PalmBeach` stays `PalmBeach`. Only the boundary, source and vintage are written.
- **Counties without a FIPS code** are linked first by name inside their state (same comparison as V42/V46: no
  case, spaces or punctuation, "Saint" = "St."), only when the match is unique, so they are never inserted twice.
- **Same name twice in a state.** Where a state has a city and a county with the same name (Virginia: Richmond,
  Fairfax, Franklin, Roanoke; Maryland: Baltimore; Missouri: St. Louis), both keep the full Census name
  (`Richmond city`, `Richmond County`), because county names are unique per state (V10).
- **Id sequences** are moved past the highest id before inserting (the `states` sequence was behind Florida's id).
- **V57 stops** with an error when a Census county is still missing after the insert, for example when V55 was not
  applied before it.
- **Never edit these files once applied** (Flyway checks each file's checksum): a newer boundary release goes in a
  new migration.

**For future imports.** New counties use the Census names (`Santa Cruz`, `St. Lucie`). An import that names a county
differently (`SantaCruz`) does not find it and creates a second county without a boundary, because imports look
counties up by name.

## Who may call the endpoints

All of them need a token (`401` without). The boundaries are read by any authenticated user (`GET /api/locations/**`
in `SecurityConfig`). The Explore endpoints keep their existing access rules; `GET /api/opportunities` stays limited
to investors and admins (`403` for other users).

## `GET /api/locations/states/boundaries`

One GeoJSON FeatureCollection (`Content-Type: application/geo+json`), one feature per state that has a boundary,
sorted by code.

| Feature property | Meaning |
|---|---|
| `code`, `name`, `fips` | `FL`, `Florida`, `12` (the feature `id` is the code) |
| `hasData` | At least one property in one of the state's counties |
| `boundarySource`, `boundaryVintage` | Census file and year |

The geometry is a MultiPolygon simplified for display (`ST_SimplifyPreserveTopology`, 0.02 degrees, about 2 km,
invisible on a map of the whole country); the whole answer is about 355 KB. There is no property count: counting
millions of properties on each call is not worth it, `hasData` stops at the first property.

```json
{ "type": "FeatureCollection",
  "features": [
    { "type": "Feature", "id": "FL",
      "properties": { "code": "FL", "name": "Florida", "fips": "12", "hasData": true,
                      "boundarySource": "US Census Bureau cartographic boundary file cb_2024_us_state_500k",
                      "boundaryVintage": "2024" },
      "geometry": { "type": "MultiPolygon", "coordinates": [[[[-80.17628, 25.52505], "..."]]] } } ] }
```

## `GET /api/locations/counties/boundaries?state=FL`

The counties of one state, sorted by name, same format. `state` is required: a two-letter code (any case) or the
state name.

| Feature property | Meaning |
|---|---|
| `id` | The county ID, the `countyId` used by the other endpoints (also the feature `id`) |
| `name`, `fips`, `state` | `Miami-Dade`, `12086`, `FL` |
| `hasData` | At least one property in the county |
| `boundarySource`, `boundaryVintage` | Census file and year |

Geometries are simplified for display at 0.0005 degrees (about 50 m, invisible on a map of one county): Florida is
about 385 KB, Texas (254 counties) about 1 MB.

| Case | Answer |
|---|---|
| `state` missing | `400` `state is required` |
| `state` blank | `400` `state must not be blank` |
| Unknown state | `400` `Unknown state: XX` |
| A state without county boundaries | `200` with an empty `features` list |

## Caching (both boundary endpoints)

Boundaries change only with a new migration, so both answers are cacheable:

- `Cache-Control: private, max-age=3600`: the browser keeps the answer for an hour (`private` because the request
  carries the user's token).
- `ETag`: a fingerprint of the exact answer (first 128 bits of its SHA-256). A request with `If-None-Match` set to
  the current ETag gets `304 Not Modified` with no body.
- The server also keeps the state answer in memory for an hour, so RDS builds it at most once an hour. The county
  answer of one state is read on each call (about 0.1 s).

The two simplification values are `BOUNDARIES_TOLERANCE_DEGREES` and `COUNTY_BOUNDARIES_TOLERANCE_DEGREES` in
`LocationService`; the database keeps the full 1:500,000 outlines.

## The `state` filter on the Explore endpoints

Every Explore endpoint accepts `state`: a two-letter code such as `FL` (any case); the state name (`Florida`) is also
accepted because property search accepted it before. One shared method, `LocationService.requireState`, resolves it,
so the rule and the error are the same everywhere: an unknown state answers `400` `Unknown state: XX`, before any
query runs. Without `state`, each endpoint behaves exactly as before.

| Endpoint | `state` | Notes |
|---|---|---|
| `GET /api/properties/search` | Existed; now checked | An unknown state used to return an empty page; it now answers `400`. The filter compares the state's ID. Saved searches and alerts that run in the background keep matching nothing for an unknown state instead of failing the run |
| `GET /api/parcels?bbox=` | New, optional | Only parcels whose property is in a county of that state |
| `GET /api/map/layers/{layerId}/features?bbox=` | New, optional | Same filter on the map layer features |
| `GET /api/opportunities` | New, optional, next to `stateId` | `stateId` keeps working. With both, they must name the same state, otherwise `400` `state and stateId name different states`. `filters.stateId` in the answer shows the state used |
| Growth data | Not done | There is no growth endpoint by area: growth is only read per property (`/api/predictions/bypropertyid`, `/api/predictions/bulk`). The filter will be added when such an endpoint exists |

`GET /api/locations/states` and `/api/locations/counties?stateId=` already existed. Once V55 and V57 are applied they
list every state and every county, not only Florida's, so the location pickers of the user preferences show them
all.

## Verification (local Docker, 2026-12-01)

Run against a local PostgreSQL 16 + PostGIS 3.4 copy of the schema on master 46b1eb8, with Keycloak on
`localhost:8090` (normal user `lic_user_a`, admin `lic_admin`). RDS was not used (it was down). As agreed for this
ticket, the checks are manual (Postman), not automated tests; existing tests were only adjusted to compile.
Postman collection: `docs/postman/SCRUM-208-state-boundaries.postman_collection.json` (21 requests, 21 / 21 passed;
set `password` and `adminPassword` before running).

| Case | Result |
|---|---|
| V54 to V57 applied on a copy with only Florida and three counties, plus a county `SantaRosa` without FIPS and both id sequences set back to 1 | 51 states, 3,144 counties (67 in Florida); Florida and the three counties keep their ids and names; `SantaRosa` gets `12113`, no duplicate; every boundary valid; a point in Miami falls in Miami-Dade |
| Each migration applied a second time | 0 states and 0 counties touched |
| State boundaries | `200`, 51 features, about 355 KB, `hasData` only for FL, `Cache-Control: private, max-age=3600`, `ETag`; same ETag in `If-None-Match`: `304` without body; no token: `401` |
| County boundaries `FL`, `fl`, `Florida` | `200`, 67 counties, about 385 KB, `hasData` on the counties with local properties; same ETag: `304`; `TX`: 254 counties |
| County boundaries `XX`, blank, missing | `400` with the messages above |
| Search `state=FL` / `florida` / `GA` / `XX` | 7 / 7 / 0 / `400` |
| Parcels in view, same box, no state / `FL` / `GA` / `XX` | 6 / 6 / 0 / `400` |
| Map features, same box, no state / `FL` / `GA` / `XX` | 6 / 6 / 0 / `400` |
| Opportunities (admin) `state=FL` / `fl` / `GA` / `XX` / `stateId=1` / `state=FL&stateId=1` / `state=FL&stateId=12` | 5 / 5 / 0 (`NO_MATCHES`) / `400` / 5 / 5 / `400`; normal user `403` (unchanged) |
