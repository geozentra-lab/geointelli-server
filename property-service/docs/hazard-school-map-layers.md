# Hazard and school map layers: flood zones, hazard risk and schools (SCRUM-216)

Three map layers drawn from the location-intelligence reference data already loaded per county (SCRUM-201 and the
school data of V44), served by the map-layer endpoints of SCRUM-54 (`GET /api/map/layers`,
`GET /api/map/layers/{layerId}/features`). No migration is added: the layers read the existing tables.

| Layer | Type | What it shows | Tables (migration) |
|---|---|---|---|
| `flood-zones` | polygon | FEMA flood hazard zones (`A`, `AE`, `VE`, `X`...) | `flood_zones` (V42), load times from `reference_dataset_loads` (V42) |
| `hazard-risk` | polygon | Census tracts with their FEMA National Risk Index scores and ratings | `census_tracts` with `nri_tract_risk` (V42) |
| `schools` | point | Open schools with their newest FLDOE grade | `schools` with `school_grades` (V44) |

A layer is listed only when its tables exist and it has data; before V42 or V44 is applied it is simply missing and
its features answer "not loaded" (`200`), like the boundary layers ([boundary-map-layers.md](boundary-map-layers.md)).

## `GET /api/map/layers`

Each layer gives its loaded counties as coverage (`Miami-Dade, FL`, or the five-digit FIPS code of a county missing
from `counties`), its feature count and its last load time:

| Layer | Feature count | Last load |
|---|---|---|
| `flood-zones` | stored zone parts with an outline: a FEMA polygon is stored cut into parts of at most 256 points, and each part is a feature (Miami-Dade: 3,637 FEMA polygons, 61,000 parts) | newest `FLOOD_ZONES` row of the import log for the loaded counties |
| `hazard-risk` | tracts that have a National Risk Index row (empty until the index is loaded) | newest of the tract and index loads |
| `schools` | open schools (`is_active`) | newest school load |

## `GET /api/map/layers/{layerId}/features?bbox=minLng,minLat,maxLng,maxLat[&county=12086]`

| Parameter | Rule |
|---|---|
| `bbox` | Required, as for every layer |
| `county` | Optional five-digit county FIPS code, checked like the boundary layers (format, then known county) |
| `state`, `incorporated` | Refused (`400`): the data are loaded per county, filter by `county` |

- **Limit**: at most 500 features (`limit`), `truncated: true` when more exist. Order: flood zones in the Special
  Flood Hazard Area (high risk) first, then the largest; tracts the largest land area first; schools the largest
  enrollment first.
- **Geometry**: GeoJSON, 5 decimals. Tracts: MultiPolygon, exact up to 0.5 degree, then simplified by span / 2000 like
  the boundary layers. Schools: Point.
- **Flood zones are drawn only in a box of at most 0.25 degree** (`FLOOD_ZONES_MAX_SPAN_DEGREES`, about a city
  district). A wider box returns no feature, its `coverage`, and `message`
  `Zoom in to see flood zones: they are drawn in boxes up to 0.25 degrees wide`. In the box, flood zones are always
  simplified by span / 2000 (about one screen pixel): exact, 500 parts of a 0.2 degree Miami box weigh 1.4 MB,
  simplified about 120 KB.
- **Nulls stay null**: a value FEMA, the Risk Index or FLDOE does not give is `null`, never `0`. A tract without an
  index row keeps every score `null`; a school never graded has `letterGrade`, `fldoeGrade` and `schoolYear` `null`; a
  school graded `I` (incomplete) has `fldoeGrade: "I"` and `letterGrade: null`.

Feature properties (the feature `id` is the row id; for tracts the 11-digit tract FIPS as a number):

```json
{ "flood-zones": { "zone": "AE", "zoneSubtype": null, "sfha": true, "staticBfe": 8.00, "depth": null,
                   "county": "12086" },
  "hazard-risk": { "tractFips": "12086000100", "county": "12086", "riskScore": 85.5, "riskRating": "Relatively High",
                   "wildfireScore": 12.3, "wildfireRating": "Very Low",
                   "coastalFloodingScore": 99.1, "coastalFloodingRating": "Very High",
                   "riverineFloodingScore": null, "riverineFloodingRating": null,
                   "hurricaneScore": 97.2, "hurricaneRating": "Very High", "nriVersion": "NRI 1.20" },
  "schools": { "name": "Coral Way K-8", "level": "COMBINATION", "sector": "PUBLIC", "schoolType": "REGULAR",
               "lowestGrade": 0, "highestGrade": 8, "enrollment": 1200, "county": "12086",
               "letterGrade": "A", "fldoeGrade": "A", "schoolYear": 2026 } }
```

Grades are numbers: `-1` Pre-K, `0` kindergarten, `1` to `12`.

### Coverage and empty areas
`coverage` lists the loaded counties the box reaches: through the county outline (`counties.boundary`, V58) when it is
stored, otherwise through the county's own rows. When it is empty, `message` names the counties the layer covers
(`No schools data for this area; the layer covers Miami-Dade, FL; Orange, FL`) or says nothing is loaded.

| Case | Answer |
|---|---|
| `state` given | `400` `state is not supported for the schools layer: filter by county (five-digit FIPS code)` |
| `incorporated` given | `400` `incorporated filters the cities layer only` |
| County not five digits / unknown | `400` `county must be a five-digit county FIPS code, e.g. 12086` / `Unknown county: 99999` |
| `county` or `incorporated` on `parcels` | `400` `county and incorporated are not supported for parcels: county filters the boundary, hazard and school layers, incorporated the cities layer` |
| Flood zones in a box wider than 0.25 degree | `200`, empty `features`, `coverage`, zoom-in `message` |
| A box with no coverage / tables missing or empty | `200`, empty `features`, `coverage: []`, `message` |

## Performance (local dev database, Miami-Dade loaded, warm cache)

| Query | Time |
|---|---|
| Catalogue: flood summary (61,000 parts counted on the county index, outline-less parts on the spatial index) | 45 ms |
| Catalogue: hazard summary (5,114 tracts) / schools summary (2,066 schools) | 16 ms / 38 ms |
| Coverage, state-wide box (flood) / Miami box (hazard, schools) | 90 ms / 35 to 200 ms |
| Flood features, 0.05 degree box / 0.2 degree box (13,300 parts in the box) | 0.06 to 0.25 s / 0.8 to 1.5 s |
| Tract features, 0.2 degree Miami box (288 tracts, exact) | 55 ms |
| School features, 0.2 degree Miami box (176 schools) | 32 ms |

The catalogue and coverage never read the flood zone parts themselves: the loaded counties come from a skip scan of
the county index, the load time from the import log.

## Tests

| Test | Checks |
|---|---|
| `MapLayerServiceImplTest` (readers mocked) | listing after the boundary layers with counties, count and load time, an empty layer left out, missing tables never queried; features with the county filter, flood zones simplified by span / 2000, the 0.25 degree flood cap (no read, zoom-in message, coverage first when empty), tracts exact in the same box, span / 2000 and truncation in a wide box, the no-coverage and not-loaded messages, every invalid filter refused before a read |
| `ReferenceLayerDatabaseTest` (opt-in, `ENVIRONMENTAL_TEST_DB_URL`, a `_test` database only) | V42 and V44 on PostgreSQL + PostGIS: without the tables the list still answers; summaries (parts with an outline, newest flood load of the log, tracts with an index row, open schools, the FIPS label of a county missing from `counties`); flood order and FEMA values, parts without outline left out; tract scores or null; schools open only with the newest grade, `I` and never-graded schools; coverage by outline and by rows; the zoom-in answer |
