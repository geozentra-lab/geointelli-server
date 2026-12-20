# Property listing — `GET /api/properties/id/{id}/listings`

Ticket SCRUM-121 (parent SCRUM-51 "Display listing details and price history"). Returns the **current listing** of a
property: its status, asking price, source and freshness. SCRUM-122 will add the listing history to the same response.

The endpoint only **reads** what is stored. No listing provider is contacted during the request.

| Data | Story | Table |
|---|---|---|
| Listings imported from an authorized source | SCRUM-119 (`docs/listing-import.md`) | `listings` (V66) |
| Link between a listing and one of our properties | SCRUM-120 (`docs/listing-property-matching.md`) | `listing_property_matches` (V70) |
| Source name and authorization | SCRUM-118 (`docs/listing-source-field-mapping.md`) | `listing_sources` (V45) |

No migration. V66 and V70 must be applied on the database (see "Errors").

## Access

`Authorization: Bearer <token>` of any signed-in account, whatever its role. No token or an invalid one: `401`. This is
not a guest read (SCRUM-212): the listing source's licence covers listing facts for our users. Properties and listings
are shared data, not records owned by a user, so there is no ownership check: two users get the same answer.

## Request

| Part | Name | Type | Rule |
|---|---|---|---|
| path | `id` | positive integer | the property ID; otherwise `400` |

## Which listing is "current"

1. The listings linked to the property with link status **`MATCHED`**. A `CONFLICT` link is under review and the other
   statuses have no property, so they are left out: no link is better than a wrong link.
2. Only listings of a source whose `authorization_status` is **`AUTHORIZED`**. A `REVOKED` source is no longer shown.
3. Only real listings: **a record of a home that was never listed is not a listing.** The source also gives
   tax-record-only `off_market` records of homes that were never listed (stored with an empty `source_listing_id`,
   V66); they are imported and matched like the others but left out here, so a property whose only linked record is
   one of them is `NO_LISTING`.
4. The most recent of them: latest `listedAt`, then latest `sourceUpdatedAt`, then highest listing ID. A missing date
   comes after every known one, and the same data always gives the same listing.

The current listing is the most recent one **whatever its status**: an older listing still marked `FOR_SALE` is never
preferred to a newer `SOLD` one, because the source may simply have stopped sending the older one. Its
`listingStatus` says whether the home is for sale.

## Response

`200 OK`:

| Field | Meaning |
|---|---|
| `propertyId` | the property ID |
| `status` | `LISTED`: a listing is linked, see `current`. `NO_LISTING`: the property exists and has no linked listing of an authorized source (a record of a home that was never listed does not count) |
| `current` | the current listing; `null` when `NO_LISTING` |
| `current.listingId` | stored listing ID |
| `current.listingStatus` | `FOR_SALE`, `PENDING`, `SOLD`, `OFF_MARKET` or `OTHER`, the five values the `listings` table allows |
| `current.askingPrice` | price asked by the seller, USD. Never the completed-sale price |
| `current.hoaFeeMonthly` | monthly homeowners association fee, USD |
| `current.listedAt` | when the home was listed |
| `current.statusChangedAt` | when the status last changed at the source |
| `current.source.code`, `.name` | the listing source, for example `REALTOR_COM`, `Realtor.com listing search` |
| `current.source.url` | absolute URL of the listing page at the source; see below. `null` when the source gives no permalink |
| `current.freshness.sourceUpdatedAt` | last change of the record at the source |
| `current.freshness.lastSeenAt` | last import that found the listing at the source |

A value the source does not give is `null`, never `0`. Dates are ISO-8601 in UTC.

`current.source.url` is built from the stored `source_permalink`. Realtor.com gives only the path of the listing page
(`permalink`); the full URL (`href`) is derived from it (see `docs/listing-source-field-mapping.md`):

| Stored permalink | `url` |
|---|---|
| a path, for example `123-Example-St_Miami_FL_33131_M00000-00000` | `https://www.realtor.com/realestateandhomes-detail/` followed by the path |
| already an absolute `http://` or `https://` URL | returned as it is |
| `null` or blank | `null` |
| any value, for a source other than `REALTOR_COM` | `null`: Realtor.com is the only source whose permalink format is known |

Listed:

```json
{
  "propertyId": 1201,
  "status": "LISTED",
  "current": {
    "listingId": 501,
    "listingStatus": "FOR_SALE",
    "askingPrice": 549000.00,
    "hoaFeeMonthly": null,
    "listedAt": "2026-11-02T14:00:00Z",
    "statusChangedAt": "2026-11-02T14:00:00Z",
    "source": {
      "code": "REALTOR_COM",
      "name": "Realtor.com listing search",
      "url": "https://www.realtor.com/realestateandhomes-detail/123-Example-St_Miami_FL_33131_M00000-00000"
    },
    "freshness": {
      "sourceUpdatedAt": "2026-12-10T08:12:00Z",
      "lastSeenAt": "2026-12-14T09:00:00Z"
    }
  }
}
```

No listing:

```json
{ "propertyId": 2040, "status": "NO_LISTING", "current": null }
```

## Errors

Body `{ "status", "error", "message", "timestamp" }`.

| Case | Status | Message |
|---|---|---|
| `id` not a number (`abc`) | `400` | `id: invalid value` |
| `id` 0 or negative | `400` | `id must be positive, got 0` |
| No token, or an invalid one | `401` | empty body |
| Unknown property | `404` | `Property not found: 999999` |
| V66 (`listings`) or V70 (`listing_property_matches`) not applied | `503` | `Listing data is not available on this server yet`; the missing migration is written to the log |

An unknown property is a `404` even when the listing tables are missing. Without the tables the answer is never
`NO_LISTING`, since the property's listings cannot be read.

## Limits

- **Only what is stored.** A listing that was not imported, or not linked by a matching run, is not shown: the property
  is `NO_LISTING`. Run `POST /api/admin/listings/matching/run` after an import.
- **Freshness depends on the imports.** The source is read in batches (weekly per county is proposed). Check
  `freshness.lastSeenAt` before trusting `FOR_SALE`.
- **No price history inside a listing.** The source gives a snapshot of each listing, not its past prices or statuses.
  A re-import of the same listing replaces its values; a relisting (new source listing ID) is a new listing. The
  history of SCRUM-122 will therefore be the property's successive listings, each with its own asking price.
- **Listing facts only.** Description text and photos are the broker's and are not imported.

## Manual checks

`docs/postman/SCRUM-121-property-listings.postman_collection.json`, on a local test database with V66 and V70 applied,
listings imported (SCRUM-119) and a matching run done (SCRUM-120). Choose the properties with:

```sql
-- a property with a linked listing (listedPropertyId)
SELECT m.property_id
FROM listing_property_matches m
JOIN listings l ON l.id = m.listing_id
JOIN listing_sources s ON s.code = l.source_code
WHERE m.status = 'MATCHED' AND s.authorization_status = 'AUTHORIZED' AND l.source_listing_id <> ''
LIMIT 1;

-- a property without one (noListingPropertyId)
SELECT p.id
FROM properties p
WHERE NOT EXISTS (SELECT 1 FROM listing_property_matches m WHERE m.property_id = p.id AND m.status = 'MATCHED')
LIMIT 1;
```

| # | Check | Expected |
|---|---|---|
| 01, 02 | Tokens of users A and B (any role) | `200` |
| 03 | Listed property | `200 LISTED`, `current` with status, source and freshness; `source.url` absolute or `null` |
| 04 | Same property as user B | the same body as 03: no ownership |
| 05 | Property without a listing | `200 NO_LISTING`, `current` null |
| 06 | Unknown property | `404` |
| 07, 08, 09 | `id` = `0`, `-5`, `abc` | `400` |
| 10 | No token | `401` |
| 11 | Invalid token | `401` |
