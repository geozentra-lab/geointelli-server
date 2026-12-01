# County crime scores (SCRUM-207)

One stored crime score per county, with its source and date, exposed for a state, a county and the county of a
property. First version, at county level only: every property of a county gets that county's figure. The crime section
of the location intelligence, postponed by SCRUM-127 (`docs/location-intelligence-risk.md`), starts here.

- **County level.** Every response says so (`geographyLevel: COUNTY` and `note`). It is never the risk of an address.
- **Missing data is `NO_DATA`**, with null values: never 0, never low. A county without a figure has no row.
- **Nothing is calculated by the application.** The migrations insert the rows; the endpoints read them.

## Data

Source: Florida Department of Law Enforcement (FDLE), *Total Index Crime by County, 1989-2020*, sheet `2020` (updated
09/2022), collected on 2026-11-30 from the
[UCR Offense Data page](https://www.fdle.state.fl.us/crime-public-safety/crime-data/criminal-justice-analytics-bureau/data-collection-section/annual-state-summary-crime-data-reports/ucr-offense-data).
Cite as: Florida Department of Law Enforcement. *Crime in Florida, 2020 Florida uniform crime report*.

| Stored | From |
|---|---|
| `source_value` | FDLE's index rate per 100,000 residents, two decimals: crimes reported to the police (murder, rape, robbery, aggravated assault, burglary, larceny, motor vehicle theft), not arrests |
| `score` | share of the 67 counties whose rate is lower than or equal to the county's, x 100 (1.49 to 100). Higher means more reported crime. Computed once when the migration was written; FDLE publishes no score |
| `rating_label` | null: FDLE publishes none |
| `data_year`, `collected_on` | 2020, 2026-11-30 |
| `method_version` | `fdle-rate-percentile-v1` |

Checks made on the sheet: 67 counties, no missing value, offenses add up to the total, rate = total / population x
100,000. The sheet spells Osceola "Osecola". The state total row is left out.

Limits:

- The score is a rank among the Florida counties, not a probability: 89.55 does not mean 89 % of risk.
- 2020 is the latest complete year found, and a pandemic year. In FDLE's 2021 file by agency, 167 of 685 agencies have
  no figures (51 counties affected). FIBRS (2021 on) is per agency and lists far fewer agencies.
- Larceny weighs a lot in the total (66 % in Miami-Dade).
- Reuse terms: no explicit terms were found on the pages read. FDLE states it is subject to Florida's Public Records Law
  (Chapter 119).

## Migrations

`V54__add_county_crime_scores.sql` (table) and `V55__insert_county_crime_scores.sql` (67 rows matched on
`counties.fips_code`), applied by hand, each in one transaction, after V42. Applying them twice changes nothing. A county
the database does not have gets no row. Never edit them once applied: new or corrected figures go in a new migration.

## Endpoints

Bearer token required, any signed-in user (SCRUM-94 baseline); no ownership, the figures belong to no user.

| Endpoint | Returns |
|---|---|
| `GET /api/locations/counties/crime-scores?stateId=` | every county of the state, sorted by name |
| `GET /api/locations/counties/{countyId}/crime-score` | one county |
| `GET /api/properties/id/{id}/location-intelligence/crime` | the score of the property's county |

| Case | HTTP |
|---|---|
| no token, or an invalid one | 401 |
| id missing, not a number or not positive | 400 |
| unknown state, county or property | 404 |
| county without a row, property without a county | 200, `NO_DATA` |

### County fields

| Field | Meaning |
|---|---|
| `countyId`, `countyName`, `stateCode` | the county |
| `geographyLevel` | always `COUNTY` |
| `status` | `AVAILABLE` or `NO_DATA` |
| `score`, `ratingLabel` | see Data; null when `NO_DATA` |
| `sourceValue`, `sourceScale` | the source's own value and its scale |
| `sourceName`, `sourceUrl`, `dataYear`, `collectedOn` | source and date |
| `methodVersion` | how the score was obtained |
| `note` | how to read it |

The property section has `propertyId`, `status`, `geographyLevel`, `county` (the fields above; null when the property
has no county) and `note`.

```json
{
  "propertyId": 1, "status": "AVAILABLE", "geographyLevel": "COUNTY",
  "county": {
    "countyId": 1, "countyName": "Miami-Dade", "stateCode": "FL", "geographyLevel": "COUNTY", "status": "AVAILABLE",
    "score": 89.55, "ratingLabel": null,
    "sourceValue": 2859.58, "sourceScale": "Index crimes per 100,000 residents",
    "sourceName": "Florida Department of Law Enforcement, Total Index Crime by County",
    "sourceUrl": "https://www.fdle.state.fl.us/home/showpublisheddocument/288/639262234767000000",
    "dataYear": 2020, "collectedOn": "2026-11-30", "methodVersion": "fdle-rate-percentile-v1",
    "note": "County-wide figure; not the risk of a specific address."
  },
  "note": "County-wide figure; not the risk of a specific address."
}
```

## Implementation

| Layer | File |
|---|---|
| Controller | `controller/CountyCrimeScoreController.java` |
| Service | `service/CountyCrimeScoreService.java`, `service/impl/CountyCrimeScoreServiceImpl.java` (`METHOD_VERSION`: the version served) |
| Repository | `repository/CountyCrimeScoreRepository.java`; `CountyRepository.findByPropertyId` |
| Entity, DTO | `entity/CountyCrimeScore.java`; `dto/CountyCrimeScoreDTO.java`, `dto/PropertyCrimeContextDTO.java` |

## Tests

| Test | Covers |
|---|---|
| `CountyCrimeScoreRepositoryTest` | reads by county, state and method version; county of a property |
| `CountyCrimeScoreServiceImplTest` | stored values, `NO_DATA`, 404, invalid ids |
| `CountyCrimeScoreControllerTest` | fields, 200, 400, 404, and 401 with the real security |
| `CountyCrimeScoreDatabaseTest` | V54 and V55 on PostgreSQL (opt-in, `ENVIRONMENTAL_TEST_DB_URL`) |

Manual checks: `docs/postman/SCRUM-207-county-crime-scores.postman_collection.json`. Set `baseUrl`, `access_token`,
`stateId` (Florida), `countyId` and `propertyId`; `idNoDataCounty` is a county without a row. Keep the token out of the
file.

## Follow-up (not in this task)

Our own score from real crime data, at county and later tract or neighborhood level: a new `method_version` inserted by
a new migration, then `METHOD_VERSION` changed. The endpoints stay the same.
