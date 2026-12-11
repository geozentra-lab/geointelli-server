# Listing import — `POST /api/admin/listings/import`, `GET /api/admin/listings`

Story SCRUM-119, subtask of SCRUM-50 "Acquire and normalize supported-market listing data". It loads the records of
the listing source chosen in SCRUM-118 (`docs/listing-source-field-mapping.md`) into the `listings` table, following
that field mapping. Matching a listing to one of our properties is SCRUM-120: nothing here links to `properties`.

## Before an import

| Condition | Otherwise |
|---|---|
| Migration `V66__add_listings.sql` applied (by hand, in one transaction) | `409` "apply migration V66 first" |
| The source is `AUTHORIZED` in `listing_sources` | `409`. `REALTOR_COM` is `PENDING` until the product owner decides; record the decision in `listing_sources.authorization_status` and `authorized_at` (SCRUM-118) |
| No other import of the same source running in this instance | `409` |

V66 because V63 and V64 are on master and V65 (tax bills, payments and valuations) is applied by hand. The
tables are read with plain SQL, not JPA: with `ddl-auto: validate`, an entity on a table that does not exist yet would
stop the application from starting.

## Tables (V66)

| Table | One row per | Key |
|---|---|---|
| `listing_imports` | successful import of one file: source, file name, `collected_at`, the counts, `rejection_counts` (JSON by reason), who and when | `id` |
| `listings` | listing event of a home at the source | unique `(source_code, source_property_id, source_listing_id)`; `source_listing_id` is `''` when the home was never listed |

`listings` holds every mapped column of SCRUM-118 (identifiers, status, asking price, last sale, source timestamps,
address, description), plus `collected_at`, `last_seen_at`, `first_import_id`, `last_import_id`, `content_hash`,
`created_at`, `updated_at`:

| Column | Meaning |
|---|---|
| `collected_at` | newest `collectedAt` of a file that held the values stored now: the file that wrote them, or a later one where they were unchanged |
| `last_seen_at` | newest `collectedAt` of a file that held the listing, with any values (also an older record that was not written); never moves back. A listing whose `last_seen_at` is older than the latest file of its area was not in that file |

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
| `fileName` | optional, at most 200 characters, no NUL character; kept for provenance |
| `collectedAt` | required, when the collector fetched the records; not in the future |
| `records` | required (`[]` for an empty file), at most 10,000; the raw objects exactly as the collector saved them |

## What happens to each record

1. **Normalized** with the SCRUM-118 mapping (`ListingNormalizationServiceImpl`):
   - `list_price` → `asking_price`, `last_sold_price` → `last_sold_price`: two columns, never mixed;
   - `price_per_sqft` kept only when the status is `for_sale` or `pending` (on a sold record it comes from the sale);
   - `status` `for_sale` → `FOR_SALE`; a ZIP+4 keeps its 5 digits; the state code is upper case;
   - a value the source does not give stays `null`, never `0`; flags `null` mean unknown, not false;
   - an identifier sent as a JSON number is read as its digits: `2971234567.0` and `2971234567` give `"2971234567"`,
     like the text `"2971234567"` (a pandas float column writes whole numbers with `.0`); a text identifier is never
     rewritten;
   - not stored: `description.text`, photos, advertisers, estimates, and tags about financing (financ, mortgage,
     foreclos, loan, assumable, payment, interest).
2. **Rejected** with a reason when it cannot be stored; the other records are still imported. A wrong value never
   fails the whole import: numbers are checked before they are rounded, so `1e999` (infinity once read) or
   `"1e300000000"` reject their record at once:

| Reason | Example |
|---|---|
| `NOT_AN_OBJECT` | `"abc"` instead of an object |
| `MISSING_PROPERTY_ID` | no `property_id` |
| `INVALID_IDENTIFIER` | `property_id` or `listing_id` over 40 characters; an identifier sent as a number that is not whole (`2971234567.5`), or a floating-point number above 2^53, which is no longer exact once read (send such identifiers as text) |
| `MISSING_STATUS`, `UNKNOWN_STATUS` | no `status`, or `"auction"` |
| `RENTAL_OUT_OF_SCOPE` | `status` `for_rent` |
| `INVALID_PRICE` | `list_price` `-5`, `"abc"`, `1e999`, `"NaN"`, `"1e300000000"`, or a number text over 40 characters |
| `TEXT_TOO_LONG` | an MLS number over 40 characters |
| `INVALID_TEXT` | a text with a NUL character (`\u0000`) inside: PostgreSQL cannot store it |
| `INVALID_DATE` | `list_date` `"yesterday"`, or a date outside the years 1800 to 2200 (`0001-01-01`, `+999999999-12-31T23:59:59Z`) |
| `INVALID_NUMBER` | `beds` `2.5`, `-1` or `1e400` |
| `INVALID_LOCATION` | no 5-digit county FIPS, ZIP not 5 digits, latitude over 90, only one coordinate |
| `UNSUPPORTED_COUNTY` | county FIPS not in our `counties` table: not a supported market |
| `DUPLICATE_IN_FILE` | same `property_id` and `listing_id` as another record of the file: the one with the latest `last_update_date` is kept, the first one when the dates are equal or missing |

Every number has at most 18 digits before the decimal point and 100 after it; a coordinate out of range is
`INVALID_LOCATION`. `rejections` is ordered by position in the file.

3. **Compared** with the stored row of the same identity, in this order:

| Case | Result |
|---|---|
| no stored row | `created` |
| stored, same values (same SHA-256 of the normalized record) | `unchanged`, values not written; `collected_at` and `last_seen_at` move up to this file |
| `last_update_date` before the stored one | `older`, nothing written but `last_seen_at` |
| `last_update_date` equal to the stored one, or missing on either side, and this file collected before the stored `collected_at` | `older`, nothing written but `last_seen_at` |
| otherwise, values changed | `updated` (`last_import_id`, `collected_at`, `last_seen_at` and `updated_at` change) |
| same `property_id`, new `listing_id` (relisting) | `created`: a new row, the previous listing is kept |

So an old file never undoes a newer one: the source's `last_update_date` decides when both records have one and they
differ, otherwise the file collected last wins. A file collected at the same time as the stored values is not older.
`last_seen_at` never moves back.

On an update, the asking-price columns keep their last known value when the new record has none: a sold record
without `list_price` keeps the last asking price, and the sale price goes to `last_sold_price` only.

4. **Written** in one transaction: the `listing_imports` row, the new rows, the updated rows and the
   `collected_at`/`last_seen_at` of the rows not written, or nothing.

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
`collectedAt`, `lastSeenAt`, `firstImportId`, `lastImportId`, `createdAt`, `updatedAt`.

## Errors

| Case | HTTP |
|---|---|
| no token | 401 |
| not an admin | 403 |
| missing `sourceCode`, `collectedAt` or `records`; `collectedAt` in the future; over 10,000 records; `fileName` over 200 characters or with a NUL character; body not JSON (also a number literal over 1,000 digits, refused by the JSON parser); read without a filter, ZIP not 5 digits, `limit` out of range | 400 |
| unknown source code | 404 |
| source not `AUTHORIZED`, V66 not applied, import of the same source running | 409 |

## Implementation

| Layer | File |
|---|---|
| Controller | `controller/AdminListingController.java` |
| Services | `service/ListingImportService.java` + `impl/ListingImportServiceImpl.java`; `service/ListingNormalizationService.java` + `impl/ListingNormalizationServiceImpl.java` |
| Repository | `repository/ListingJdbcRepository.java` (plain SQL); `ListingSourceRepository` (SCRUM-118) for the source |
| DTO | `ListingImportRequest`, `ListingImportResultDTO`, `ListingRecord`, `ListingDTO` |
| Types | `entity/ListingStatus`, `entity/ListingRejectionReason`, `exception/InvalidListingRecordException` |
| Migration | `V66__add_listings.sql` |
| Tests | `ListingNormalizationServiceImplTest`, `ListingImportServiceImplTest` (no database); `AdminListingSecurityTest` (HTTP); `ListingDatabaseTest` (opt-in, on a local `_test` database: migration, writes, older and last-seen rules) |

No security change (`/api/admin/**` already requires the admin role).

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
| 4 | import (2 kept, 4 rejected with reasons), same file again (unchanged), read-back (asking and sale prices apart, identifiers and timestamps kept, no broker text), price drop (updated), sold (asking price kept), older record (not written), relisting (new row), empty file, impossible values (each record rejected, the import still answers 200) | **local only**: V66 applied, county 12086 present, `REALTOR_COM` set to `AUTHORIZED` locally |
