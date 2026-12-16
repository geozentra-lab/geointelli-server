# Listing to property matching — `POST /api/admin/listings/matching/run`, `GET /api/admin/listings/matches`, `GET /api/admin/listings/match-coverage`

Story SCRUM-120, subtask of SCRUM-50. It links the listings imported by SCRUM-119 (`docs/listing-import.md`, table
`listings`) to our properties, keeps every listing that cannot be linked for review with a reason, and reports the
match coverage. It links a listing to a property; it does **not** check that a user owns the property or may market it.

Rule of the whole story: **no link is better than a wrong link.** A listing is linked only when the evidence points to
exactly one property. Nothing is guessed, and the first of several candidates is never chosen.

## Before a run

| Condition | Otherwise |
|---|---|
| `V66__add_listings.sql` applied (SCRUM-119) | `409` "Apply migration V66 (listings) first" |
| `V68` (`county_subdivisions`, `counties.type`) and `V69` (`properties.subdivision_id`, folio unique per county and town) applied. Both come from SCRUM-224 (PR #352), which must be merged before this story: V70 refers to `county_subdivisions` | `409` naming V68 or V69 |
| `V70__add_listing_property_matches.sql` applied, by hand, in one transaction: `psql -1 -f V70__add_listing_property_matches.sql` | `409` naming V70 |
| No other matching run in this instance | `409` |

V70 adds one table and changes no existing table or row. Without imported listings, a run checks nothing and the
coverage is all zeros.

## Table `listing_property_matches` (V70)

One row per listing (key `listing_id`): the latest outcome. Running again updates the row; it never adds a second one.

| Column | Meaning |
|---|---|
| `status` | `MATCHED`, `CONFLICT`, `AMBIGUOUS`, `UNMATCHED` or `UNRESOLVED` (below) |
| `reason` | why it is not (clearly) linked; null only for `MATCHED` |
| `property_id` | the linked property; set only for `MATCHED` and `CONFLICT` |
| `subdivision_id` | the assessing town of the linked property (Connecticut); null in Florida and Arizona |
| `method` | `ADDRESS_AND_PARCEL` or `ADDRESS` for a link |
| `candidate_property_ids` | the properties the evidence pointed to (several for `AMBIGUOUS`; the new ones for `CONFLICT`) |
| `evidence` | JSON: county, address and parcel candidates, towns, city hint, and for `CONFLICT` the latest outcome |
| `matched_at` | when the link was made; kept while the link stays |
| `checked_at`, `listing_updated_at` | when the listing was last checked, and its `listings.updated_at` then |

The table's checks refuse a `MATCHED`/`CONFLICT` row without a property, a property on any other status, and a
`MATCHED` row with a reason.

## Evidence

| Evidence | From the listing | In our data |
|---|---|---|
| County or region | `county_fips` (a stable code, the same on every database) | `counties.fips_code`; `counties.type` `REGION` for the nine Connecticut planning regions |
| Address | `street_number`, `street_direction`, `street_name`, `street_suffix`, `unit`, `zip_code` | `addresses` of the properties of that county: `street_number`, `street_prefix`, `street_name`, `street_suffix`, `street_suffix_direction`, `unit`, first 5 digits of `zip` |
| Parcel | `latitude`, `longitude` | the properties owning a parcel (`parcels.geom`) of that county that contains the point |
| Town (Connecticut) | none directly | `properties.subdivision_id` of the candidates, checked against `county_subdivisions` |

Addresses are compared after normalization: upper case, no punctuation, dotted initials joined ("N.W." = "NW"), USPS
abbreviations for street types and directions ("North" = "N", street type "Drive" = "DR", and a street type written as
the last word of the name: name "Ocean Drive" = name "OCEAN" with type "DR"), numbered streets as a bare number
("8th", "8TH", "Eighth" and "8" are the same street: Miami-Dade stores "SW 8 ST", Broward "NE 3 STREET", Palm Beach
"8TH", a listing says "SW 8th St"), unit without its designator ("Apt #CU-2" = "CU2", "Unit 0105" = "105"). A street
type or direction counts only when both sides have one. A listing with a unit must have the same unit; a listing
without a unit keeps the candidates without a unit, or all of them when every one has a unit (a condominium building
without a unit number stays several properties). A listing without a unit is never linked to a building whose units
are properties of their own (other properties have it as `parent_property_id`): `AMBIGUOUS SEVERAL_PROPERTIES`.

At most 500 properties with the listing's house number (in its county, and its ZIP when it has one) and 500 parcel
owners under its point are used. More than that (a listing without a ZIP searches the whole county): `AMBIGUOUS
TOO_MANY_CANDIDATES`, since the 500 read may miss the right property or a second one.

**A folio is never used.** The listing has no county parcel number (the provider's `tax_parcel_id` is its own key, and
`apn` is not mapped, see `docs/listing-source-field-mapping.md`). A folio is unique only within a county and, in
Connecticut, within a town of the region: properties are found by address and by the parcel shape, never by
`PropertyRepository.findByFolioAndCounty_Id` or another folio lookup that accepts only a county.

## Decision

### 1. County

The county is the listing's `county_fips` in `counties`. Unknown: `UNRESOLVED COUNTY_NOT_FOUND`. No usable address
(house number and street name) and no coordinates: `UNRESOLVED LISTING_LOCATION_MISSING` (`TOWN_EVIDENCE_MISSING` in a
region).

### 2. Town (Connecticut planning regions)

A county is town-scoped when its type is `REGION`, or when a candidate property has a town. Then, before any link:

| Situation | Outcome |
|---|---|
| The region has no town in `county_subdivisions` | `UNRESOLVED TOWN_REFERENCE_MISSING` |
| No candidate at all | `UNMATCHED NO_PROPERTY` (the whole region was searched) |
| A candidate property has no town (`subdivision_id` empty), or refers to a nested borough/city instead of a town | `UNRESOLVED PROPERTY_TOWN_MISSING` |
| A candidate's town belongs to another county or region | `AMBIGUOUS TOWN_OUTSIDE_REGION` |
| The candidates are in two or more towns (same address in two towns, or the address in one town and the parcel in another) | `AMBIGUOUS TOWN_CONFLICT` |
| All candidates in one town of the region | that town; step 3 decides within it, and a link records the town |

The town comes only from the properties the address and the parcel point to, and it is checked against the region.
The listing's `city` is a postal name (it may be a village, a borough or a neighbouring town) and a ZIP code can cover
several towns: neither ever selects a town. When the city equals the name of a town or of a nested borough/city of the
region, it is written into `evidence.cityHint` (a borough with its parent town) for the reviewer, and nothing else.

Florida and Arizona properties have no town (`subdivision_id` null): this step is skipped and the county alone scopes
the candidates, as before V69.

### 3. Address and parcel

| Address candidates | Parcel owners | Outcome |
|---|---|---|
| exactly 1 | none (no coordinates, or no parcel there) | `MATCHED`, method `ADDRESS` |
| exactly 1 | include it, or its building (`parent_property_id`, a condominium unit) | `MATCHED`, method `ADDRESS_AND_PARCEL` |
| exactly 1, a building with units, listing without a unit | none, or include it | `AMBIGUOUS SEVERAL_PROPERTIES` |
| exactly 1 | only other properties | `AMBIGUOUS EVIDENCE_CONFLICT` |
| several | confirm exactly one of them | `MATCHED`, method `ADDRESS_AND_PARCEL` |
| several | otherwise | `AMBIGUOUS SEVERAL_PROPERTIES` |
| none | some | `AMBIGUOUS PARCEL_ONLY`: a parcel alone is not enough (one building parcel holds many units) |
| none | none | `UNMATCHED NO_PROPERTY` |

### Reasons

| Reason | Status | Category in the report |
|---|---|---|
| `COUNTY_NOT_FOUND` | UNRESOLVED | REFERENCE_DATA_MISSING |
| `TOWN_REFERENCE_MISSING` | UNRESOLVED | REFERENCE_DATA_MISSING |
| `PROPERTY_TOWN_MISSING` | UNRESOLVED | REFERENCE_DATA_MISSING |
| `LISTING_LOCATION_MISSING` | UNRESOLVED | LISTING_DATA_MISSING |
| `TOWN_EVIDENCE_MISSING` | UNRESOLVED | LISTING_DATA_MISSING |
| `TOWN_CONFLICT` | AMBIGUOUS | AMBIGUOUS_EVIDENCE |
| `TOWN_OUTSIDE_REGION` | AMBIGUOUS | AMBIGUOUS_EVIDENCE |
| `SEVERAL_PROPERTIES` | AMBIGUOUS | AMBIGUOUS_EVIDENCE |
| `EVIDENCE_CONFLICT` | AMBIGUOUS | AMBIGUOUS_EVIDENCE |
| `PARCEL_ONLY` | AMBIGUOUS | AMBIGUOUS_EVIDENCE |
| `TOO_MANY_CANDIDATES` | AMBIGUOUS | AMBIGUOUS_EVIDENCE |
| `NO_PROPERTY` | UNMATCHED | NO_PROPERTY_MATCH |
| `EXISTING_LINK_CONFLICT` | CONFLICT | LINK_CONFLICT |

So the report tells missing reference data (ours: county, towns, property towns) and missing listing data apart from
listings for which no property exists.

## Rematching and review

A run checks, by listing id from `afterListingId` (0 by default):

- listings never checked;
- listings whose `listings.updated_at` is newer than their last check (a re-import changed them);
- with `recheckUnmatched=true`, also the listings not `MATCHED` (`CONFLICT`, `AMBIGUOUS`, `UNMATCHED`,
  `UNRESOLVED`): use it after loading properties, towns or parcels that may resolve them;
- with `recheckMatched=true`, also the `MATCHED` listings.

Without a recheck, a checked listing is not selected again until it changes, so the same call made again continues
with the next listings: calling until `more` is `false` checks every listing once, whatever the outcomes. A rechecked
listing stays selectable, so a recheck continues with `afterListingId` set to the `lastListingId` of the previous
call, until `more` is `false`. Listings not `MATCHED` are not checked again on every run, so they never hold back the
newer listings.

When a listing already has a link (`MATCHED` or `CONFLICT`):

| New outcome | Stored |
|---|---|
| `MATCHED` to the same property | `MATCHED`, link and `matched_at` kept, `evidence` refreshed |
| anything else (another property, ambiguous, unmatched, unresolved) | `CONFLICT EXISTING_LINK_CONFLICT`: the link, its town, method and `matched_at` are **kept**; `candidate_property_ids` holds the new property or candidates and `evidence.latestOutcome` the new status, reason and property |

A link is never replaced or removed by a run. A `CONFLICT` goes back to `MATCHED` when a later run agrees with the link
again. The review queue is `GET /api/admin/listings/matches` with status `CONFLICT`, `AMBIGUOUS`, `UNMATCHED` or
`UNRESOLVED`; each outcome shows the listing's address, its candidates and the evidence. Deciding a listing by hand is
not part of this story.

Each batch of 200 listings is written in its own transaction: a run stopped half way keeps the batches done, and the
next run continues with the rest (for a recheck: from the last listing id it stored).

## Endpoints

All three require the admin realm role (`/api/admin/**`): no token `401`, another role `403`. Listings and properties
are shared reference data, not records owned by a user, so there is no per-user ownership check.

### `POST /api/admin/listings/matching/run`

| Parameter | Rule |
|---|---|
| `sourceCode` | optional, any letter case; unknown `404` |
| `countyFips` | optional, 5 digits (`12086`, `09110`); otherwise `400` |
| `recheckMatched` | optional, `false` by default |
| `recheckUnmatched` | optional, `false` by default |
| `afterListingId` | optional, 0 or more, 0 by default: only listings with a larger id; otherwise `400` |
| `maxListings` | optional, 1 to 50,000, 10,000 by default; otherwise `400` |

```json
{
  "sourceCode": null, "countyFips": null, "recheckMatched": false, "recheckUnmatched": false,
  "afterListingId": 0, "lastListingId": 1311,
  "startedAt": "2026-12-14T10:00:00Z", "finishedAt": "2026-12-14T10:00:04Z",
  "checked": 1200, "matched": 950, "newlyMatched": 940, "conflict": 2, "ambiguous": 120, "unmatched": 80,
  "unresolved": 48,
  "reasonCounts": [ { "reason": "TOWN_CONFLICT", "count": 3 }, { "reason": "SEVERAL_PROPERTIES", "count": 100 } ],
  "more": false
}
```

`checked = matched + conflict + ambiguous + unmatched + unresolved`. `lastListingId`: the id of the last listing
checked, `null` when none was. `more: true`: the run stopped at `maxListings` and listings are still waiting; run
again (for a recheck, with `afterListingId` = `lastListingId`).

### `GET /api/admin/listings/matches`

| Parameter | Rule |
|---|---|
| `status` | optional: `MATCHED`, `CONFLICT`, `AMBIGUOUS`, `UNMATCHED`, `UNRESOLVED`, any letter case; otherwise `400` |
| `reason` | optional, one of the reasons above; otherwise `400` |
| `sourceCode`, `countyFips` | as above |
| `propertyId` | optional, positive: the listings linked to it or having it among the candidates |
| `page`, `size` | page from 0; size 1 to 200, 50 by default; otherwise `400` |

```json
{
  "content": [ {
    "listingId": 42, "sourceCode": "REALTOR_COM", "sourcePropertyId": "9876543210", "sourceListingId": "2971234567",
    "listingStatus": "FOR_SALE", "addressLine": "12 Main St", "unit": null, "city": "Unionville", "zipCode": "06085",
    "countyFips": "09110", "countyName": "Capitol",
    "status": "AMBIGUOUS", "reason": "TOWN_CONFLICT", "reasonCategory": "AMBIGUOUS_EVIDENCE",
    "propertyId": null, "propertyFolio": null, "townGeoid": null, "townName": null, "method": null,
    "candidatePropertyIds": [9001, 9002],
    "evidence": { "county": "09110 Capitol (REGION)", "addressCandidates": [9001], "parcelCandidates": [9002],
                  "towns": ["0911027600 Farmington", "0911004300 Berlin"] },
    "matchedAt": null, "checkedAt": "2026-12-14T10:00:03Z"
  } ],
  "page": 0, "size": 50, "totalElements": 1, "totalPages": 1
}
```

Most recently checked first. Nothing matching: `content` empty, `totalElements` 0.

### `GET /api/admin/listings/match-coverage`

Optional `sourceCode` and `countyFips`, as above.

```json
{
  "sourceCode": null, "countyFips": null,
  "listings": 1300, "matched": 950, "conflict": 2, "ambiguous": 120, "unmatched": 80, "unresolved": 48,
  "notChecked": 100, "matchedPercent": 73.1,
  "byReasonCategory": [ { "category": "REFERENCE_DATA_MISSING", "count": 40 }, { "category": "NO_PROPERTY_MATCH", "count": 80 } ],
  "byReason": [ { "status": "UNRESOLVED", "reason": "PROPERTY_TOWN_MISSING", "category": "REFERENCE_DATA_MISSING", "count": 40 } ],
  "byMethod": [ { "method": "ADDRESS_AND_PARCEL", "count": 900 }, { "method": "ADDRESS", "count": 52 } ],
  "byCounty": [ { "countyFips": "09110", "countyName": "Capitol", "countyType": "REGION", "listings": 300,
                  "matched": 200, "conflict": 0, "ambiguous": 40, "unmatched": 20, "unresolved": 40,
                  "notChecked": 0, "matchedPercent": 66.7 } ]
}
```

`listings = matched + conflict + ambiguous + unmatched + unresolved + notChecked`. Percentages have one decimal and are
`null` when there is no listing. No listing at all: every count 0 and every list empty.

## Rollout

1. V66 (listings), V68 and V69 applied on the target database; for Connecticut, the town reference rows loaded and the
   Connecticut properties imported with both `county_id` (planning region) and `subdivision_id` (assessing town).
   Until then Connecticut listings stay `UNRESOLVED` or `UNMATCHED` with their reason; nothing is linked by guess.
2. Apply V70: `psql -1 -f property-service/src/main/resources/db/migration/V70__add_listing_property_matches.sql`.
3. Import listings (SCRUM-119), run `POST /api/admin/listings/matching/run` until `more` is `false`, read
   `GET /api/admin/listings/match-coverage`.
4. After loading more properties, towns or parcels: run with `recheckUnmatched=true`, then again with
   `afterListingId` = the `lastListingId` returned, until `more` is `false`.

## Manual verification

Postman collection `docs/postman/SCRUM-120-listing-property-matching.postman_collection.json`:

| Case | Expected |
|---|---|
| Florida listing with the address of one property, point in its parcel | `MATCHED ADDRESS_AND_PARCEL` |
| Same folio in two Florida counties | only the property of the listing's county |
| Condominium building, listing without a unit | `AMBIGUOUS SEVERAL_PROPERTIES` |
| Address of one property, point in another property's parcel | `AMBIGUOUS EVIDENCE_CONFLICT` |
| Connecticut: two towns of one region with the same folio, listing at the address in town A | linked to town A's property, `townName` A |
| Connecticut: same address in two towns | `AMBIGUOUS TOWN_CONFLICT` |
| Connecticut: candidate's town in another region | `AMBIGUOUS TOWN_OUTSIDE_REGION` |
| Connecticut: listing city = another town's or a borough's name | town still taken from the property; city only in `evidence.cityHint` |
| Connecticut: property without town / region without towns | `UNRESOLVED PROPERTY_TOWN_MISSING` / `TOWN_REFERENCE_MISSING` |
| Listing without address and coordinates | `UNRESOLVED LISTING_LOCATION_MISSING` |
| Run twice | the second run checks nothing; no duplicate row |
| Run with `recheckUnmatched=true` | the listings not matched are checked again, same outcomes |
| Linked listing whose evidence changes | `CONFLICT`, link kept |
| Invalid input (`countyFips=12`, `maxListings=0`, `status=DONE`, `size=500`) | `400` |
| Unknown `sourceCode` | `404` |
| No token / non-admin token | `401` / `403` |
| No listings | run `checked: 0`; coverage all zeros |
