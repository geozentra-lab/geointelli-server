# Map overlays: crime below county level, transit and future development (SCRUM-218)

The prototype `/heatmaps` page had three overlays with no stored data behind them: crime below county level, transit
and future development. This ticket picks a free source for each one, stores it in five new tables (migration V76),
loads it with the reference-data loader of SCRUM-201, and serves it as five map layers through the map-layer
endpoints of SCRUM-54 (`GET /api/map/layers`, `GET /api/map/layers/{layerId}/features`).

| Overlay | Layer | Type | Source | Table (V76) |
|---|---|---|---|---|
| Crime | `crime` | polygon | counties: the county crime score already stored (SCRUM-207, `county_crime_scores`); cities: FBI NIBRS incidents per city police agency | `place_crime_rates` |
| Future development | `building-permits` | polygon | US Census Bureau Building Permits Survey: new housing units authorized per month, per county and per city | `building_permit_counts` |
| Future development | `development-permits` | point | Miami-Dade County building permits, new construction only | `development_permits` |
| Transit | `transit-stops` | point | Miami-Dade DTPW bus stops, Metrorail and Metromover stations | `transit_stops` |
| Transit | `transit-routes` | line | Miami-Dade DTPW bus routes, Metrorail, Metromover and Tri-Rail lines | `transit_routes` |

**Rule for every value:** what a source does not give is `null`, never `0`, and every figure carries its level, its
year or months and its source. The county crime score and the city crime rate are different measures: the map shows
them side by side, it never mixes them into one number.

## Sources

All are free public data. Files are made by the scripts in
`counties/florida_location/scripts/` (outside the repository); each folder has a README with the download date,
licence and row counts. The source files are never copied into the repository.

| Data | Source and licence | Script | Files | Rows (Florida) | Refresh |
|---|---|---|---|---|---|
| City crime | FBI Crime Data Explorer, NIBRS downloads per state (`FL-<year>.zip`); US government public data. Cities matched to Census places (`cb_2024_12_place_500k`) | `12_fbi_city_crime_rates.py` | `crime/fbi_city_rates/florida_<year>.csv` | 2022: 47 cities, 2023: 83, 2024: 103, 2025: 134 | yearly |
| New housing permits | US Census Bureau, Building Permits Survey (`www2.census.gov/econ/bps/`), monthly county and place files 2022-01 to 2026-11; US government public data | `13_census_building_permits.py` | `census_building_permits/florida_county_month.csv`, `florida_place_month.csv` | 3,953 county months, 22,000 place months | monthly |
| Development permits | Miami-Dade County Open Data Hub, "Building Permits Issued By Miami-Dade County"; county open data, "as is", credit "Miami-Dade County" | `14_miami_dade_permits.py` | `miami_dade_permits/miami_dade_permits.csv` | 77,985 new-construction permits 2020-01-01 to 2026-08-13 (77,641 with a folio) | weekly |
| Transit | Miami-Dade County Open Data Hub, DTPW layers (bus stops, bus routes, Metrorail, Metromover, Tri-Rail); same licence | `15_miami_dade_transit.py` | `transit_miami_dade/transit_stops.csv`, `transit_routes.csv` | 8,969 stops (6,507 bus stops active), 103 lines | when the county edits its layers |

Choices made with the product owner:

- **Crime**: city police agencies only. County sheriffs, universities and state agencies are left out because their
  area is not a city; the county level comes from the county score already stored. An agency that reported part of a
  year keeps its `months_reported`, so a half year is never shown as a full one.
- **Building permits**: new privately-owned housing only (buildings, units and value by building size). Shops,
  offices, schools and hospitals are not in this survey: they come from the Miami-Dade permits.
- **Development permits**: application type `NEW` only. Alterations, repairs, additions and demolitions (395,065 of
  the 473,050 permits downloaded) are not stored. **No people's names** are stored: the owner, contractor and
  architect fields are not even requested from the county's server.
- **Transit**: the Miami-Dade files replace, as the documented source, the RDS tables `bus_stop`, `bus_routes`,
  `metro_rail_stations` and `metro_mover_station` that were loaded by hand earlier from the same county layers. Those
  old tables are not changed by this ticket.

## Tables (migration `V76__add_map_overlay_reference_data.sql`)

Apply it by hand in **one transaction** after V42 (`counties.fips_code`, `reference_dataset_loads`) and V61
(`place_boundaries`):

```
psql "host=... dbname=geozentra ..." -v ON_ERROR_STOP=1 -1 -f src/main/resources/db/migration/V76__add_map_overlay_reference_data.sql
```

It adds five tables and changes no existing table or row. Disk space once Florida and Miami-Dade are loaded: about
55 MB (`development_permits` about 36 MB with its indexes, the four others under 20 MB together). The tables are not
mapped to JPA entities (`ddl-auto: validate` is unaffected).

| Table | Key | What one row is |
|---|---|---|
| `place_crime_rates` | `(agency_ori, data_year)` | one city police agency and year: population served, months reported, incidents, offenses against persons, property and society; `incidents_per_1000` is computed by the database. `place_geoid` references `place_boundaries`; a places reload that drops the city deletes its rows |
| `building_permit_counts` | `(geography_level, geography_key, period_month)` | one county (`COUNTY`) or permit-issuing place (`PLACE`) and month: buildings, units and value for 1, 2, 3-4 and 5+ unit buildings; `units_total`, `value_total` computed; `imputed` = the Census estimated the figures because the office sent no report. `place_geoid` is set for an incorporated place we hold, `NULL` for the unincorporated part of a county; a places reload that drops the place sets it back to `NULL` and keeps the figures |
| `development_permits` | `(source_key, permit_number)` | one permit: dates, application type, residential (`R`) or commercial (`C`), proposed use, description, estimated value, square feet, units, floors, address. `property_id` and `geom` come from the property with the same folio in the same county |
| `transit_stops` | `(source_key, mode, source_stop_id)` | one stop or station: `BUS`, `METRORAIL`, `METROMOVER` or `COMMUTER_RAIL`; active or not, wheelchair access, shelters, benches; point |
| `transit_routes` | `(source_key, mode, source_route_id)` | one bus route or rail line, its pieces merged into one MultiLineString |

## Loading

Same endpoint, job type and rules as the other reference data ([environmental-reference-data.md](environmental-reference-data.md)):
one `REFERENCE_DATA_IMPORT` job per file, the whole file in one transaction, logged in `reference_dataset_loads`.

```
POST /api/ingestion/import/{dataset}?stagedFile=...&sourceState=FL&downloadedOn=yyyy-MM-dd
```

| `dataset` | `stagedFile` (relative to the staging directory) | Replaces in the state |
|---|---|---|
| `place-crime-rates` | `florida_location/crime/fbi_city_rates/florida_<year>.csv` (one per year) | the rows of the years in the file |
| `building-permits` | `florida_location/census_building_permits/florida_county_month.csv`, then `florida_place_month.csv` | the rows of the same level and months as the file |
| `development-permits` | `florida_location/miami_dade_permits/miami_dade_permits.csv` | the permits of the sources in the file (`MIAMI_DADE_COUNTY`) |
| `transit-stops` | `florida_location/transit_miami_dade/transit_stops.csv` | the stops of the sources in the file (`MIAMI_DADE_DTPW`) |
| `transit-routes` | `florida_location/transit_miami_dade/transit_routes.csv` | the routes of the sources in the file |

`downloadedOn` is the `Downloaded:` date of the folder's README. `county` is not used: the five files are statewide or
per source.

**Order:** load the state's places (`places`, SCRUM-209) before `place-crime-rates`, and the county's properties and
parcels before `development-permits`.

- `place-crime-rates` refuses the whole file when one city is missing from `place_boundaries`:
  `the place 1245000 is not in place_boundaries: load the state's places (places dataset) first`.
- A `places` reload deletes the state's cities that are no longer in the file. Their crime rows go with them (a crime
  row only describes its city); their permit rows stay, unlinked (`place_geoid` `NULL`), like an unincorporated area.
  Load the places again before reloading crime for that city.
- `development-permits` loads even without properties; a permit whose folio has no stored property (or no parcel)
  keeps `property_id` and `geom` `NULL` and is not drawn. Loading the permits again after the parcels places them.

### How a permit is placed

The county's permit layer has no map geometry. The loader looks up the property with the same folio **in the same
county** (`counties.fips_code` = `county_fips5`, then `properties (county_id, folio)`), keeps its `property_id`, and
places the permit on a point inside that property's parcel (`ST_PointOnSurface`, only for a valid 4326 parcel). A
folio of another county is never matched.

### Checks (400 before anything is stored, or the job fails with `INVALID_ROW file:row`)

| Check | Example message |
|---|---|
| A required column is missing from the header | as for every reference file |
| The first row is not in the import state | as for every reference file |
| `place_geoid` not 7 digits of the state | `place_geoid 1345000 is not a 7-digit place of the state 12` |
| FBI agency id | `agency_ori must be a 9-character FBI agency id such as FL0130600, not FL01` |
| Year, months, population | `months_reported must be between 1 and 12, not 13` |
| A permit row of another state | `state_fips 13 is not the state 12 of this import` |
| A county row's key | `a COUNTY row's geography_key must be its county_fips5 12086, not 12011` |
| A month | `period_month must be the first day of its month, not 2026-03-15` |
| Transit mode | `mode` must be `BUS`, `METRORAIL`, `METROMOVER` or `COMMUTER_RAIL` |
| Source key | `source_key must be upper-case words joined by '_', e.g. MIAMI_DADE_COUNTY, not miami` |
| A line | `geom_wkt must be a WKT LINESTRING or MULTILINESTRING` |
| Duplicate keys in one file | the file is refused with the first duplicate |
| Text longer than its column | `name is longer than 160 characters` |

## Map layers

### `GET /api/map/layers`

Each of the five layers is listed after the boundary, hazard and school layers **only when its table exists and has
data**, with its coverage (`Miami-Dade, FL`, or the county FIPS of a county missing from `counties`), feature count
and last load time from `reference_dataset_loads`. Before V76 is applied the layers are simply missing.

### `GET /api/map/layers/{layerId}/features?bbox=minLng,minLat,maxLng,maxLat[&county=12086]`

| Parameter | Rule |
|---|---|
| `bbox` | Required, as for every layer |
| `county` | Optional five-digit county FIPS code (format, then known county) |
| `state`, `incorporated` | Refused (`400`): filter by `county` |

At most 500 features (`truncated: true` when more exist); GeoJSON with 5 decimals; outlines and lines exact up to
0.5 degree, then simplified by span / 2000. A box outside the data answers `200` with no feature and a message such as
`No transit-stops data for this area; the layer covers Miami-Dade, FL`.

| Layer | Features | Order |
|---|---|---|
| `crime` | the county outlines with their **newest** county score, and the city outlines with their FBI rate of the **newest full year** (12 months reported), or the newest year when none is full | counties first, then cities, the largest first |
| `building-permits` | county and city outlines with the sums of the **newest 12 months** of each level, counted per state, so a state loaded up to an older month still shows; cities only when they are a Census place we hold | counties first, the largest first |
| `development-permits` | new-construction permits placed on a parcel | newest issued first |
| `transit-stops` | **active** stops only | rail stations first, then bus stops |
| `transit-routes` | lines | rail first, then the longest bus routes |

Feature properties:

```json
{ "crime (county)": { "level": "COUNTY", "name": "Miami-Dade", "county": "12086", "score": 62.5, "rating": "High",
                      "sourceValue": 4120.3, "sourceScale": "...", "method": "...", "year": 2024, "source": "..." },
  "crime (city)":   { "level": "CITY", "name": "Miami", "county": "12086", "placeGeoid": "1245000",
                      "incidentsPer1000": 40.82, "incidents": 18350, "population": 449514, "monthsReported": 12,
                      "year": 2024, "source": "FBI Crime Data Explorer, NIBRS", "sourceUrl": "https://cde.ucr.cjis.gov/..." },
  "building-permits": { "level": "COUNTY", "name": "Miami-Dade County", "county": "12086", "placeGeoid": null,
                        "unitsAuthorized": 14250, "singleFamilyUnits": 3100, "twoToFourUnits": 150, "fivePlusUnits": 11000,
                        "constructionValue": 3120000000, "periodStart": "2025-12-01", "periodEnd": "2026-11-01",
                        "months": 12, "estimatedMonths": 0, "source": "US Census Bureau, Building Permits Survey" },
  "development-permits": { "source": "MIAMI_DADE_COUNTY", "permitNumber": "2024012345", "issuedOn": "2024-05-02",
                           "residentialCommercial": "R", "proposedUse": "SINGLE FAMILY RESIDENCE",
                           "description": "NEW 2 STORY SFR", "estimatedValue": 450000.00, "squareFeet": 3200,
                           "units": 1, "floors": 2, "address": "123 SW 1 ST", "city": "MIAMI", "completedOn": null,
                           "propertyId": 1234567, "county": "12086" },
  "transit-stops": { "mode": "METRORAIL", "name": "Brickell", "stopId": "BRICKELL", "municipality": "Miami",
                     "wheelchairAccessible": true, "shelters": null, "benches": null,
                     "source": "MIAMI_DADE_DTPW", "county": "12086" },
  "transit-routes": { "mode": "BUS", "routeId": "100", "shortName": "100",
                      "name": "DOWNTOWN-AVENTURA MALL VIA MIABEACH", "source": "MIAMI_DADE_DTPW", "county": "12086" } }
```

The numbers above are illustrations of the shape, not real figures. `estimatedMonths` counts the months the Census
estimated because the office sent no report.

| Case | Answer |
|---|---|
| `state` given | `400` `state is not supported for the transit-stops layer: filter by county (five-digit FIPS code)` |
| `incorporated` given | `400` `incorporated filters the cities layer only` |
| County not five digits / unknown | `400` `county must be a five-digit county FIPS code, e.g. 12086` / `Unknown county: 99999` |
| `county` or `incorporated` on `parcels` | `400` `county and incorporated are not supported for parcels: county filters the boundary, hazard, school and overlay layers, incorporated the cities layer` |
| A box outside the data / V76 missing or empty | `200`, empty `features`, `coverage: []`, `message` |

## Limits

- **Crime below county level** covers only the cities whose police report to NIBRS (Florida: 73 % of the population
  in 2025). Unincorporated areas have the county score only. A city missing from the layer has no data: it is not
  "safe".
- **Development permits and transit** cover Miami-Dade only for now. Another county or transit agency is a new file
  with its own `source_key`; it does not change the tables or the layers.
- The Census monthly files hold the first published figures; late reports appear only in the yearly totals.
- RDS: V76 and the five loads are applied only when approved. The time of each layer is to be measured on RDS
  after the loads.

## Tests

| Test | Checks |
|---|---|
| `MapOverlayReferenceRowsTest` | each mapper on real-looking rows: required columns, ranges, place and agency formats, month rule, modes, source keys, WKT lines |
| `MapOverlayReferenceSqlTest` | target tables, V76 as the required migration, duplicate keys, the unknown-place check, delete scopes and inserts |
| `MapOverlayReferenceDataDatabaseTest` (opt-in, `ENVIRONMENTAL_TEST_DB_URL`, a `_test` database only) | V76 on PostgreSQL + PostGIS: the crime rate computed, a year replaced, an unknown city refused; permit totals; a places reload that drops a city deletes its crime rows and unlinks its permits; a permit placed on its folio's parcel, a folio of another county not linked, a duplicate refused; transit sources replaced and every load logged |
| `MapOverlayLayerDatabaseTest` (opt-in, same database) | the catalogue lists the five layers with coverage; crime newest county score and newest full city year; building permits summed over the newest 12 months of each state (a state with older data still shown); points and lines in their order, inactive stops hidden; the message for a box outside the data; the filters |
| `MapLayerServiceImplTest` | the overlay layers routed like the hazard and school layers; the parcels message |
| `IngestionLaunchServiceImplTest` | each overlay file checked against the chosen state by its key column; a missing V76 table answers 409 |

Manual checks: [postman/SCRUM-218-map-overlays.postman_collection.json](postman/SCRUM-218-map-overlays.postman_collection.json)
(29 requests: the five imports, the catalogue, each layer in a Miami box, a box outside the data, invalid filters and a
re-import without duplicates; set `password` and `adminPassword`, they are left empty).
