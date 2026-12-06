# Boundary map layers: cities, ZIP codes and neighborhoods (SCRUM-209)

Three map layers drawn from sourced boundary polygons, served by the existing map-layer endpoints of SCRUM-54
(`GET /api/map/layers`, `GET /api/map/layers/{layerId}/features`):

| Layer | What it shows | Source | Loaded coverage |
|---|---|---|---|
| `cities` | Census places: cities, towns, villages, and census designated places (CDPs) | US Census Bureau cartographic boundary files 2024, Places, 1:500,000 | Florida, Arizona |
| `zips` | ZIP code areas: Census ZIP Code Tabulation Areas (ZCTA) | US Census Bureau cartographic boundary files, ZCTA 2020, 1:500,000 | Florida, Arizona |
| `neighborhoods` | Official city neighborhoods, as each city publishes them | City of Miami GIS; City of Orlando Open Data | City of Miami, City of Orlando only |

Nothing is derived or invented: no boundary is built from property neighborhood names or codes, and no census tract,
ZIP or municipal boundary is relabelled as a neighborhood. An area without data answers with an explicit
"no coverage" message (see [Coverage](#coverage-and-empty-areas)).

## Sources and real coverage

### `cities`: Census places
- File: `cb_2024_<state>_place_500k.zip` (https://www2.census.gov/geo/tiger/GENZ2024/shp/), public domain.
- **A CDP is not a city.** A census designated place is a named community inside the unincorporated county (Kendall,
  Westchester). Every feature says which kind it is: `type` (`CITY`, `TOWN`, `VILLAGE`, `CDP`) and `incorporated`.
- The file has no county: the county list is computed (counties holding at least 1 % of the place's area).
- Names repeat across states (Miami, FL and Miami, AZ): filter by state.

| State | Places | CITY | TOWN | VILLAGE | CDP |
|---|---|---|---|---|---|
| FL | 956 | 267 | 123 | 21 | 545 |
| AZ | 467 | 46 | 45 | 0 | 376 |

### `zips`: Census ZCTA
- File: `cb_2020_us_zcta520_500k.zip` (https://www2.census.gov/geo/tiger/GENZ2020/shp/), public domain. 2020 is the
  current release: ZCTAs are redrawn only at each decennial census (no 2022 to 2024 file exists).
- **A ZCTA is not a USPS boundary.** USPS publishes no ZIP polygons (a ZIP is a set of delivery routes); a ZCTA is
  the Census Bureau's area approximation of it, and a ZIP used only for PO boxes or one building has no ZCTA. Every
  feature carries `kind: "Census ZCTA (area approximation of the USPS ZIP code)"`.
- A ZCTA belongs to one state, the one holding the largest share of its area, so it is stored once; its counties
  may lie in another state (three Arizona ZCTAs on the Navajo Nation reach Utah or New Mexico).

| State | ZCTAs | In more than one county | Reaching another state |
|---|---|---|---|
| FL | 1,013 (32003 to 34997) | 122 | 0 |
| AZ | 416 (85003 to 86556) | 44 | 3 (86044, 86504, 86514) |

### `neighborhoods`: official city neighborhoods
| Source key | Publisher and layer | Terms | Vintage | Neighborhoods |
|---|---|---|---|---|
| `miami-city` | City of Miami, Department of Innovation and Technology, GIS Team: `gis.miami.gov/gis/rest/services/Maps/Neighborhoods/MapServer/0` ("Miami Neighborhoods") | Public / Open Access, (c) 2024 City of Miami | 2024 (no edit date published) | 104 |
| `orlando-city` | City of Orlando Open Data hub: `services5.arcgis.com/mMuoPCaIYD4wEgDl/arcgis/rest/services/OrlandoPoliticalNeighborhoods/FeatureServer/0` | provided as is (City of Orlando GIS disclaimer) | 2026-11-29 (layer last edit) | 125 |

- **City of Miami coverage is not Miami-Dade County**, and City of Orlando coverage is not Orange County: Hialeah,
  Coral Gables, Kendall and every other city or unincorporated area have no neighborhood data.
- Miami: 104 polygons, all valid, no overlaps, 99.3 % of their area inside the Census city limits. Orlando: 125
  polygons, 7 invalid as published (repaired at import), 6 small overlaps kept as published, 86 % inside the Census
  city limits: "Sunbridge/Camino" and "Sunbridge/ICP" lie outside them (a development area the City lists as its own).
- **Not used**, after checking (2026-12-02): neighborhood *association* layers of Tampa, St. Petersburg, Fort
  Lauderdale, Phoenix and Tucson (HOAs, condos, civic groups, block watches: overlapping, partial, 42 % to 96 % of the
  city, with members' contact data), and commercial products (not official, redistribution not allowed). No official
  neighborhood layer was found for Miami Beach, Jacksonville, Scottsdale or Mesa.
- Another city is added when it publishes its own neighborhood polygons: one more source file and one import, no code
  change (see [Adding a neighborhood source](#adding-a-neighborhood-source)).

## Data: tables and migrations

| Migration | Table | Stable identifier | Replaced by an import |
|---|---|---|---|
| `V61__add_place_boundaries.sql` | `place_boundaries` | `geoid` (unique) | the places of the file's state |
| `V62__add_zcta_boundaries.sql` | `zcta_boundaries` | `zcta` (unique) | the ZCTAs of the file's state |
| `V63__add_neighborhood_boundaries.sql` | `neighborhood_boundaries` | (`source_key`, `source_feature_id`) (unique) | the neighborhoods of the file's sources only |

Each table stores the name and jurisdiction (state, counties, and for neighborhoods the municipality and its Census
place GEOID), a `geometry(MultiPolygon, 4326)` that cannot be empty, `source`, `source_url`, `vintage`,
`source_file` and `loaded_at`, with a GiST index on the geometry, an index on the state and a GIN index on the
counties. Apply each by hand in one transaction (`psql -1 -f ...`), V61, V62, V63 in order; they add tables only.
Load history (dataset, source, download date, file, rows read and loaded, job) goes to `reference_dataset_loads`.

## Loading and refreshing

The source files are prepared outside the repository, in the data folder `boundaries/` under the staging directory
(`INGESTION_STAGING_DIRECTORY`), by three scripts; its `README.md` gives the sources, dates and counts:

| Script | Output |
|---|---|
| `scripts/01_census_places.py` | `places/florida.csv`, `places/arizona.csv` |
| `scripts/02_census_zcta.py` | `zcta/florida.csv`, `zcta/arizona.csv` |
| `scripts/03_city_neighborhoods.py` | `neighborhoods/miami.csv`, `neighborhoods/orlando.csv` (gis.miami.gov answers only from a US connection) |

Each file is loaded by the reference-data import of SCRUM-201 (admin), one job per file, followed in
`GET /api/ingestion/jobs/{id}` and `GET /api/admin/import-jobs?type=REFERENCE_DATA_IMPORT`:

```
POST /api/ingestion/import/places?stagedFile=boundaries/places/florida.csv&sourceState=FL&downloadedOn=2026-12-02
POST /api/ingestion/import/zcta?stagedFile=boundaries/zcta/florida.csv&sourceState=FL&downloadedOn=2026-12-02
POST /api/ingestion/import/neighborhoods?stagedFile=boundaries/neighborhoods/miami.csv&sourceState=FL&downloadedOn=2026-12-02
```

- **Re-importing never duplicates.** Rows are upserted on their stable identifier (a row keeps its id); the rows of
  the same scope that are no longer in the file are deleted. A places or ZCTA file touches only its state; a
  neighborhood file touches only its own sources, so re-importing Miami never changes Orlando.
- **Checked before a job starts** (400): missing or future `downloadedOn`, a county given, a missing column, an empty
  file, a first row of another state. 409 when the table's migration is missing ("apply migration V61 first").
- **Checked row by row** (the job fails with `INVALID_ROW file:row`, nothing is changed): identifiers and FIPS
  codes, the state of every row, place types, areas, the WKT shape.
- **Checked after the load** (the whole file rolls back otherwise): rows stored = rows read; every stored polygon
  valid and not empty. Polygons are repaired with `ST_MakeValid`; Census files are in NAD83 (EPSG:4269) and stored
  in WGS 84 (EPSG:4326).
- **Arizona on RDS** needs the Arizona counties with FIPS codes (SCRUM-208, migrations V58 and V59) before its
  places and ZCTAs can be imported: the import finds a state's FIPS code through its counties.
- **Refresh**: Census places yearly (a new `cb_<year>` file), ZCTAs after the 2030 census, city neighborhoods when the
  city edits its layer (Orlando gives a last edit date; Miami gives none). Re-run the script, then import the file.

### Adding a neighborhood source
Only a layer a city publishes as its own neighborhoods, covering the city, with terms allowing reuse. Add an entry
to `SOURCES` in `03_city_neighborhoods.py` (a new `source_key`, the layer URL, its id and name fields, the city and
its Census place GEOID), run it and import the new file. The catalogue and the coverage message list the new city.

## API

All map-layer endpoints need a token (`401` without).

### `GET /api/map/layers`
A boundary layer is listed only when its table exists (its migration is applied) and holds data, with its coverage:
the loaded states (`cities`, `zips`) or cities (`neighborhoods`), its feature count and the time of the last load.
Before V61 to V63 are applied the boundary layers are simply missing; the list, and `parcels`, keep answering `200`.

```json
[ { "id": "parcels", "...": "..." },
  { "id": "cities", "name": "Cities, towns, villages and census designated places", "type": "polygon",
    "source": "US Census Bureau cartographic boundary files, Places, 1:500,000",
    "coverage": ["AZ", "FL"], "featureCount": 1423, "lastUpdated": "2026-12-02T11:44:02.1" },
  { "id": "zips", "coverage": ["AZ", "FL"], "featureCount": 1429, "...": "..." },
  { "id": "neighborhoods", "coverage": ["City of Miami, FL", "City of Orlando, FL"], "featureCount": 229, "...": "..." } ]
```

### `GET /api/map/layers/{layerId}/features?bbox=minLng,minLat,maxLng,maxLat`

| Parameter | Layers | Rule |
|---|---|---|
| `bbox` | all | Required; four numbers, WGS 84, in range, min before max |
| `state` | all | Optional; code or name, any case (`FL`, `Florida`); on `parcels` (SCRUM-208) the state of the parcels' properties, blank meaning every state |
| `county` | boundary layers | Optional; five-digit county FIPS (`12086`); must be in `state` when both are given |
| `incorporated` | `cities` | Optional; `true` municipalities only, `false` CDPs only |

- **Limit**: at most **500 features** (`limit`), the largest land area first; `truncated: true` when more exist.
- **Geometry**: GeoJSON MultiPolygon, 5 decimals (about 1 m). Exact outlines when the box spans at most 0.5 degree
  (`EXACT_OUTLINE_MAX_SPAN_DEGREES`); a wider box gets outlines simplified by its span / 2000 degrees
  (`SIMPLIFY_SPAN_DIVISOR`; a whole state: about 400 m, under one screen pixel). The tables keep the full outlines.
  Measured: a whole-Florida box 621 KB for `cities`, 601 KB for `zips`; a Miami box 34 KB.
- `parcels` keeps its answer: no `properties`, `coverage` or `message`. It takes the `state` filter of SCRUM-208
  ([state-boundaries.md](state-boundaries.md)); `county` and `incorporated` are refused for it (400).

Feature properties:

| Layer | Properties |
|---|---|
| `cities` | `geoid`, `name`, `fullName` (`Miami city`), `type`, `incorporated`, `state`, `counties`, `source`, `vintage` |
| `zips` | `zcta`, `name` (the ZCTA code, as label), `kind`, `state`, `counties`, `source`, `vintage` |
| `neighborhoods` | `sourceId`, `name` (as published), `municipality`, `municipalityGeoid`, `state`, `counties`, `sourceKey`, `source`, `sourceUrl`, `vintage` |

```json
{ "layerId": "neighborhoods", "limit": 500, "count": 1, "truncated": false,
  "features": [ { "id": 33, "geometry": { "type": "MultiPolygon", "coordinates": [[[["...", "..."]]]] },
                  "properties": { "sourceId": "33", "name": "East Little Havana", "municipality": "Miami",
                                  "municipalityGeoid": "1245000", "state": "FL", "counties": ["12086"],
                                  "sourceKey": "miami-city",
                                  "source": "City of Miami GIS, Neighborhoods (Miami Neighborhoods layer), Public / Open Access, (c) 2024 City of Miami",
                                  "sourceUrl": "https://gis.miami.gov/gis/rest/services/Maps/Neighborhoods/MapServer/0",
                                  "vintage": "2024" } } ],
  "coverage": ["City of Miami, FL"] }
```

### Coverage and empty areas
`coverage` lists the loaded areas the box reaches: states whose data's extent meets the box (`cities`, `zips`), or
cities with at least one neighborhood in the box (`neighborhoods`, so Hialeah, next to Miami, is not covered).
When it is empty, `message` says so and names what the layer covers:

```json
{ "layerId": "neighborhoods", "limit": 500, "count": 0, "truncated": false, "features": [], "coverage": [],
  "message": "No neighborhoods data for this area; the layer covers City of Miami, FL; City of Orlando, FL" }
```

| Case | Answer |
|---|---|
| `bbox` missing / malformed / out of range / not ordered | `400` |
| Unknown state, blank state | `400` `Unknown state: XX` / `state must not be blank` |
| County not five digits / unknown / in another state | `400` `county must be a five-digit county FIPS code` / `Unknown county: 99999` / `county 12086 is not in the state AZ` |
| `incorporated` on `zips` or `neighborhoods` | `400` `incorporated filters the cities layer only` |
| `county` or `incorporated` on `parcels` | `400` `county and incorporated are not supported for parcels: county filters the boundary, hazard and school layers, incorporated the cities layer` (SCRUM-216) |
| Unknown layer | `404` |
| A box with no coverage | `200`, empty `features`, `coverage: []`, `message` |
| A boundary layer whose migration is not applied, or with nothing loaded | `200`, empty `features`, `coverage: []`, `message` `No cities data is loaded yet` |

## Verification (local Docker, 2026-12-02)

Run against a local PostgreSQL 16 + PostGIS 3.4 copy of the schema on master f659f27 with V61 to V63 applied, and
Keycloak on `localhost:8090` (`lic_user_a`, admin `lic_admin`). RDS was not used (it was down). Automated tests are
listed in [Tests](#tests).
Postman collection: `docs/postman/SCRUM-209-boundary-map-layers.postman_collection.json`, 28 requests, **28 / 28
passed** (set `password` and `adminPassword` before running).

| Check | Result |
|---|---|
| Imports | places FL 956/956, AZ 467/467; ZCTA FL 1,013/1,013, AZ 416/416; neighborhoods Miami 104/104, Orlando 125/125; every job `COMPLETED`, rows read = rows stored = source feature count; one `reference_dataset_loads` row per file |
| Geometry | every stored polygon valid, not empty, SRID 4326 |
| Re-import of the same file | same counts, same ids (Miami city id 522, ZCTA 33139 id 479), the other state or source untouched (same load time) |
| A place removed from the file | that place deleted, the rest of the state and the other state untouched; restored by the full file |
| Wrong state, missing column, bad value on row 6, future date | `400`, `400`, job `FAILED` `INVALID_ROW ...:6` with nothing changed, `400` |
| Sample against the source map | Miami: Brickell Business District, Bird Grove East, Bird Grove West, Citrus Grove, East Grove; Orlando: Central Business District, College Park, Lake Nona South, Baldwin Park, Thornton Park: same source id, outline difference under 0.02 % of the area (6-decimal rounding); downtown Miami falls in Brickell Business District and downtown Orlando in Central Business District, as on the city maps |
| Bounding boxes | Miami box: 22 places, 33 ZIPs, 104 neighborhoods; Phoenix box: 15 places, 61 ZIPs; Orlando box: 96 neighborhoods |
| Limit | whole-Florida box: 500 features, `truncated: true`, 621 KB |
| No coverage | Atlanta box (cities, zips), Hialeah, Kendall and Phoenix boxes (neighborhoods): `200`, empty, `coverage: []`, message |
| Invalid input | bbox, state, county (format, unknown, other state), `incorporated` on zips, `county` on parcels: `400`; unknown layer `404`; no token `401` |
| Parcels | answer unchanged (`id`, `folio`, `geometry` only) |

## Tests

| Test | Checks |
|---|---|
| `MapLayerServiceImplTest` (reader mocked) | a layer whose table is missing is not listed and never queried; loaded layers follow `parcels` with coverage, count and load time, an empty one is left out; features: missing table gives the "not loaded" answer without a query, exact outlines in a small box, span / 2000 in a wide one, 500 and `truncated`, the no-coverage message with and without a state, every invalid filter refused before a read; on `parcels` the SCRUM-208 state filter is applied (blank: every state; unknown: refused before a read) and `county` and `incorporated` are refused |
| `BoundaryLayerDatabaseTest` (opt-in, `ENVIRONMENTAL_TEST_DB_URL`, a `_test` database only) | V61 to V63 and the three imports on PostgreSQL + PostGIS: without the tables the list still answers; places stored with their kind, WGS 84, valid MultiPolygons; features largest first, filtered by `incorporated`, county, state and limit; coverage and the Hialeah message; state and county lookup; a re-import keeps ids, removes what left the file and leaves another neighborhood source alone |
