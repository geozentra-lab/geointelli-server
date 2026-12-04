# Listing import — `POST /api/admin/listings/import`, `GET /api/admin/listings`

Story SCRUM-119, subtask of SCRUM-50 "Acquire and normalize supported-market listing data". It loads the records of
the listing source chosen in SCRUM-118 (`docs/listing-source-field-mapping.md`) into the `listings` table, following
that field mapping. Matching a listing to one of our properties is SCRUM-120: nothing here links to `properties`.

## Before an import

| Condition | Otherwise |
|---|---|
| Migration `V63__add_listings.sql` applied (by hand, in one transaction) | `409` "apply migration V63 first" |
| The source is `AUTHORIZED` in `listing_sources` | `409`. `REALTOR_COM` is `PENDING` until the product owner decides; record the decision in `listing_sources.authorization_status` and `authorized_at` (SCRUM-118) |
| No other import of the same source running in this instance | `409` |

V63 is the first number free on every branch (V56 to V62 are used by SCRUM-208, SCRUM-209 and SCRUM-132). The
tables are read with plain SQL, not JPA: with `ddl-auto: validate`, an entity on a table that does not exist yet would
stop the application from starting.

## Tables (V63)

| Table | One row per | Key |
|---|---|---|
| `listing_imports` | successful import of one file: source, file name, `collected_at`, the counts, `rejection_counts` (JSON by reason), who and when | `id` |
| `listings` | listing event of a home at the source | unique `(source_code, source_property_id, source_listing_id)`; `source_listing_id` is `''` when the home was never listed |

`listings` holds every mapped column of SCRUM-118 (identifiers, status, asking price, last sale, source timestamps,
address, description), plus `collected_at`, `first_import_id`, `last_import_id`, `content_hash`, `created_at`,
`updated_at`.

## Request

```
POST /api/admin/listings/import          admin realm role
{
  "sourceCode": "REALTOR_COM",
  "fileName": "miami_33136_2026-11-20.json",
  "collectedAt": "2026-11-20T08:00:00Z",
  "records": [ { "property_id": "9876543210", "listing_id": "2971234567", "status": "for_sale", ... } ]
}
```

| Field | Rule |
|---|---|
| `sourceCode` | required, any letter case; unknown code `404` |
| `fileName` | optional, at most 200 characters, kept for provenance |
| `collectedAt` | required, when the collector fetched the records; not in the future |
| `records` | required (`[]` for an empty file), at most 10,000; the raw objects exactly as the collector saved them |

## What happens to each record

1. **Normalized** with the SCRUM-118 mapping (`ListingNormalizationServiceImpl`):
   - `list_price` → `asking_price`, `last_sold_price` → `last_sold_price`: two columns, never mixed;
   - `price_per_sqft` kept only when the status is `for_sale` or `pending` (on a sold record it comes from the sale);
   - `status` `for_sale` → `FOR_SALE`; a ZIP+4 keeps its 5 digits; the state code is upper case;
   - a value the source does not give stays `null`, never `0`; flags `null` mean unknown, not false;
   - not stored: `description.text`, photos, advertisers, estimates, and tags about financing (financ, mortgage,
     foreclos, loan, assumable, payment, interest).
2. **Rejected** with a reason when it cannot be stored; the other records are still imported:

| Reason | Example |
|---|---|
| `NOT_AN_OBJECT` | `"abc"` instead of an object |
| `MISSING_PROPERTY_ID` | no `property_id` |
| `INVALID_IDENTIFIER` | `property_id` or `listing_id` over 40 characters |
| `MISSING_STATUS`, `UNKNOWN_STATUS` | no `status`, or `"auction"` |
| `RENTAL_OUT_OF_SCOPE` | `status` `for_rent` |
| `INVALID_PRICE` | `list_price` `-5` or `"abc"` |
| `TEXT_TOO_LONG` | an MLS number over 40 characters |
| `INVALID_DATE` | `list_date` `"yesterday"` |
| `INVALID_NUMBER` | `beds` `2.5` or `-1` |
| `INVALID_LOCATION` | no 5-digit county FIPS, ZIP not 5 digits, latitude over 90, only one coordinate |
| `UNSUPPORTED_COUNTY` | county FIPS not in our `counties` table: not a supported market |
| `DUPLICATE_IN_FILE` | same `property_id` and `listing_id` earlier in the same file (the first one is kept) |

3. **Compared** with the stored row of the same identity:

| Case | Result |
|---|---|
| no stored row | `created` |
| stored, same values (same SHA-256 of the normalized record) | `unchanged`, nothing written |
| stored, values changed | `updated` (`last_import_id`, `collected_at` and `updated_at` change) |
| `last_update_date` older than the stored one | `older`, nothing written: an old file never undoes a newer one |
| same `property_id`, new `listing_id` (relisting) | `created`: a new row, the previous listing is kept |

On an update, the asking-price columns keep their last known value when the new record has none: a sold record
without `list_price` keeps the last asking price, and the sale price goes to `last_sold_price` only.

4. **Written** in one transaction: the `listing_imports` row, the new rows and the updated rows, or nothing.

## Response

```json
{
  "importId": 12, "sourceCode": "REALTOR_COM", "fileName": "miami_33136_2026-11-20.json",
  "collectedAt": "2026-11-20T08:00:00Z", "importedAt": "2026-12-03T15:00:00Z", "importedBy": "<user id>",
  "read": 1200, "created": 1150, "updated": 30, "unchanged": 15, "older": 0, "rejected": 5,
  "rejectionCounts": [ { "reason": "NOT_AN_OBJECT", "count": 0 }, { "reason": "MISSING_PROPERTY_ID", "count": 3 }, ... ],
  "rejections": [ { "index": 17, "sourcePropertyId": null, "sourceListingId": "2971234999",
                    "reason": "MISSING_PROPERTY_ID", "detail": "property_id is missing" } ],
  "rejectionsTruncated": false
}
```

`read = created + updated + unchanged + older + rejected`. `rejectionCounts` lists every reason, 0 included;
`rejections` lists the first 100 rejected records with their position in `records` (from 0).

## Reading the stored listings

```
GET /api/admin/listings?sourceCode=REALTOR_COM&sourcePropertyId=9876543210
GET /api/admin/listings?zipCode=33136&limit=50
```

At least one of `sourcePropertyId` and `zipCode`; `sourceCode` defaults to `REALTOR_COM`; `limit` 1 to 200, default 50.
Ordered by property, most recent listing first. Each item: `id`, `sourceCode`, `listing` (the normalized values),
`collectedAt`, `firstImportId`, `lastImportId`, `createdAt`, `updatedAt`.

## Errors

| Case | HTTP |
|---|---|
| no token | 401 |
| not an admin | 403 |
| missing `sourceCode`, `collectedAt` or `records`; `collectedAt` in the future; over 10,000 records; body not JSON; read without a filter, ZIP not 5 digits, `limit` out of range | 400 |
| unknown source code | 404 |
| source not `AUTHORIZED`, V63 not applied, import of the same source running | 409 |

## Implementation

| Layer | File |
|---|---|
| Controller | `controller/AdminListingController.java` |
| Services | `service/ListingImportService.java` + `impl/ListingImportServiceImpl.java`; `service/ListingNormalizationService.java` + `impl/ListingNormalizationServiceImpl.java` |
| Repository | `repository/ListingJdbcRepository.java` (plain SQL); `ListingSourceRepository` (SCRUM-118) for the source |
| DTO | `ListingImportRequest`, `ListingImportResultDTO`, `ListingRecord`, `ListingDTO` |
| Types | `entity/ListingStatus`, `entity/ListingRejectionReason`, `exception/InvalidListingRecordException` |
| Migration | `V63__add_listings.sql` |

No security change (`/api/admin/**` already requires the admin role). No automated tests (ticket).

## Open points

- The collector files (`counties/florida_realtor/`) were not available while this was written; the code follows the
  field names of the SCRUM-118 mapping. Check one real file before the first import (field names, and whether a file
  is a JSON array or one object per line).
- The collector currently drops the `source` block (MLS number); SCRUM-118 asks to keep it.

## Manual checks (Postman)

`docs/postman/SCRUM-119-listing-import.postman_collection.json`, variables as in SCRUM-118 (`baseUrl`, `keycloakUrl`,
`clientId`, `adminUser`/`adminPassword`, `user`/`password`; passwords empty in the file).

| Folder | Checks | Database |
|---|---|---|
| 1 | 401 without a token, 403 without the admin role | any |
| 2 | 400 for each invalid input, 404 unknown source | any, nothing written |
| 3 | 409 while `REALTOR_COM` is `PENDING` | any, nothing written |
| 4 | import (2 kept, 4 rejected with reasons), same file again (unchanged), read-back (asking and sale prices apart, identifiers and timestamps kept, no broker text), price drop (updated), sold (asking price kept), older record (not written), relisting (new row), empty file | **local only**: V63 applied, county 12086 present, `REALTOR_COM` set to `AUTHORIZED` locally |
