# Property listing — `GET /api/properties/id/{id}/listings`

Tickets SCRUM-121 and SCRUM-122 (parent SCRUM-51 "Display listing details and price history"). Returns the **current
listing** of a property (its status, asking price, source and freshness) and one page of its **history**: the observed
asking-price and status changes of its listings (SCRUM-122).

The endpoint only **reads** what is stored. No listing provider is contacted during the request.

| Data | Story | Table |
|---|---|---|
| Listings imported from an authorized source | SCRUM-119 (`docs/listing-import.md`) | `listings` (V66) |
| Link between a listing and one of our properties | SCRUM-120 (`docs/listing-property-matching.md`) | `listing_property_matches` (V70) |
| Source name and authorization | SCRUM-118 (`docs/listing-source-field-mapping.md`) | `listing_sources` (V45) |
| Asking-price and status changes of each listing | SCRUM-122 (this document, "History") | `listing_observations` (V72) |

V66, V70 and V72 must be applied on the database (see "Errors" and "Applying V72").

## Access

`Authorization: Bearer <token>` of any signed-in account, whatever its role. No token or an invalid one: `401`. This is
not a guest read (SCRUM-212): the listing source's licence covers listing facts for our users. Properties and listings
are shared data, not records owned by a user, so there is no ownership check: two users get the same answer.

## Request

| Part | Name | Type | Rule |
|---|---|---|---|
| path | `id` | positive integer | the property ID; otherwise `400` |
| query | `historyPage` | integer, optional | history page, from `0` (default `0`); below `0` or not a number: `400` |
| query | `historySize` | integer, optional | entries per history page, `1` to `100` (default `20`); otherwise `400` |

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
| `history` | one page of the history, see "History": `content`, `page`, `size`, `totalElements`, `totalPages`, `first`, `last` (the project's usual page format) |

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
  },
  "history": {
    "content": [
      {
        "listingId": 501,
        "change": "PRICE_CHANGE",
        "listingStatus": "FOR_SALE",
        "askingPrice": 549000.00,
        "previousAskingPrice": 575000.00,
        "changedAt": "2026-12-10T08:12:00Z",
        "observedAt": "2026-12-14T09:00:00Z",
        "source": {
          "code": "REALTOR_COM",
          "name": "Realtor.com listing search",
          "url": "https://www.realtor.com/realestateandhomes-detail/123-Example-St_Miami_FL_33131_M00000-00000"
        }
      },
      {
        "listingId": 501,
        "change": "FIRST_SEEN",
        "listingStatus": "FOR_SALE",
        "askingPrice": 575000.00,
        "previousAskingPrice": null,
        "changedAt": "2026-11-02T14:00:00Z",
        "observedAt": "2026-11-05T09:00:00Z",
        "source": { "code": "REALTOR_COM", "name": "Realtor.com listing search", "url": "https://www.realtor.com/..." }
      }
    ],
    "page": 0, "size": 20, "totalElements": 2, "totalPages": 1, "first": true, "last": true
  }
}
```

No listing:

```json
{
  "propertyId": 2040, "status": "NO_LISTING", "current": null,
  "history": { "content": [], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0, "first": true, "last": true }
}
```

## History

The source gives a snapshot of each listing, not its past prices, and a re-import replaces the stored values. So
every import records what changed in `listing_observations` (V72), in the same transaction as the listings:

- a new listing gets a first entry;
- a stored listing gets an entry when its **status** or its **asking price** differs from its latest entry;
- a re-import with the same status and price adds nothing, whatever else changed (HOA fee, address, flags), and so
  does a file older than the stored listing, which is not written at all;
- a record with an empty `source_listing_id` (a home never listed at the source) gets no entries: it is not a listing.

The history of a property is the entries of the listings shown by "Which listing is current" rules 1 to 3 (linked with
`MATCHED`, `AUTHORIZED` source, real listings), so a relisting of the home (new source listing ID) appears as a second
listing with its own entries.

| Field | Meaning |
|---|---|
| `listingId` | the listing the entry belongs to |
| `change` | `FIRST_SEEN`: first entry of the listing. `PRICE_CHANGE`: the asking price changed. `STATUS_CHANGE`: the status changed. `PRICE_AND_STATUS_CHANGE`: both, in the same import |
| `listingStatus` | status after the change |
| `askingPrice` | asking price after the change, USD |
| `previousAskingPrice` | asking price of the previous entry of the same listing; `null` for `FIRST_SEEN`, even on a later page |
| `changedAt` | when the record changed at the source (its last update date); `null` when the source gives none |
| `observedAt` | when the import that saw the change collected its file; always known |
| `source` | `code`, `name`, `url`, as in `current.source` |

**Order.** Newest first: by `changedAt`, or `observedAt` when `changedAt` is `null`, then by entry (the order the entries
were recorded). The same data always gives the same order and the same pages. `previousAskingPrice` and `change` always
compare with the entry recorded just before, whatever the order shown. These agree, except when an entry has no
`changedAt` and the next one of the same listing does: for example, the first entry has no source date and was
observed on 5 Dec, and the next file, collected on 12 Dec, gives a source date of 20 Nov. The newer entry is then shown
after the older one, and its `previousAskingPrice` is the price of the entry shown just before it.

**Asking prices only.** `askingPrice` and `previousAskingPrice` are what the seller asks. A completed-sale price is
never put in the history: a `SOLD` entry keeps the last asking price, because the import keeps the last known asking
price when the source sends none. Completed sales are the county sales of the property.

**When it starts.** Entries exist from the first import that saw a listing. For a listing stored before V72, the
`FIRST_SEEN` entry holds its values when V72 was applied, which is not necessarily its original asking price. A change
that happened between two imports is dated by the source (`changedAt`); several changes between two imports are seen
as one.

**Pages.** `historyPage` and `historySize` choose the page; `totalElements` counts all entries. A page past the last
one is `200` with an empty `content` and the true totals.

## Applying V72

`V72__add_listing_observations.sql`: in one transaction (`psql -1 -f ...`), after V66. It adds the table, one first
entry per stored listing (records with an empty `source_listing_id`, homes never listed at the source, get none) and
an index on `listings (last_import_id)`, which lets each import find the listings it wrote without reading the whole
table. It changes no existing row. From then on the listing import refuses to run without it (`409`, "apply migration
V72 first"), so a price change is never overwritten without being recorded.

**Deploy order.** Apply V72 right before deploying this code, and run no listing import in between:

- code first, V72 later: until V72 is applied, this endpoint answers `503` for every property and the import `409`;
- V72 first, then an import by the previous code: that import writes no entries. A listing it created has no history
  (`current` is shown with an empty history) until a later import writes it again with any changed value, and a price
  or status change it wrote is lost.

## Errors

Body `{ "status", "error", "message", "timestamp" }`.

| Case | Status | Message |
|---|---|---|
| `id` not a number (`abc`) | `400` | `id: invalid value` |
| `id` 0 or negative | `400` | `id must be positive, got 0` |
| `historyPage` below 0 | `400` | `historyPage must be 0 or greater, got -1` |
| `historySize` 0, or above 100 | `400` | `historySize must be between 1 and 100, got 0` |
| `historyPage` or `historySize` not a number | `400` | `historyPage: invalid value` |
| No token, or an invalid one | `401` | empty body |
| Unknown property | `404` | `Property not found: 999999` |
| V66 (`listings`), V70 (`listing_property_matches`) or V72 (`listing_observations`) not applied | `503` | `Listing data is not available on this server yet`; the missing migration is written to the log |

An unknown property is a `404` even when the listing tables are missing. Without the tables the answer is never
`NO_LISTING`, since the property's listings cannot be read.

## Limits

- **Only what is stored.** A listing that was not imported, or not linked by a matching run, is not shown: the property
  is `NO_LISTING`. Run `POST /api/admin/listings/matching/run` after an import.
- **Freshness depends on the imports.** The source is read in batches (weekly per county is proposed). Check
  `freshness.lastSeenAt` before trusting `FOR_SALE`.
- **History only from our imports.** The source gives no past prices, so the history holds only the changes our
  imports saw (see "History"): nothing before a listing's first import, and one entry for several changes between two
  imports.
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

### History (SCRUM-122)

`docs/postman/SCRUM-122-listing-history.postman_collection.json`, on a local test database with V66, V70 and V72
applied and the SCRUM-120 test data: listing `t120-01` imported at 500,000 (changed at the source on 2026-12-01) and
`MATCHED` to property `12001`; property `1` without a listing. Folder 0 imports, through `POST /api/admin/listings/import`,
a price drop to 480,000 (changed 2026-12-10), the same file again, then a sale record without an asking price
(changed 2026-12-18). Running the collection again gives the same results.

| # | Check | Expected |
|---|---|---|
| 0 | Price drop, same file again, sale | `200`; the repeated file writes nothing |
| 1 | History, default page | `LISTED`, `current` `SOLD`; 3 entries newest first: `STATUS_CHANGE` (480,000 → 480,000, `SOLD`), `PRICE_CHANGE` (500,000 → 480,000), `FIRST_SEEN` (500,000); no sale price |
| 2, 3, 4 | `historySize=1`, pages 0, 1 and 2 | one entry each; page 1 still gives `previousAskingPrice` 500,000; `first` and `last` right |
| 5 | Page 5 | `200`, empty `content`, `totalElements` 3 |
| 6 | Same request as user B | the same body: no ownership |
| 7, 8 | Property without a listing, pages 0 and 3 | `NO_LISTING`, empty history |
| 9 to 13 | `historyPage=-1`, `historySize` 0, 101, `abc`, `historyPage=abc` | `400` with the messages of "Errors" |
| 14, 15 | Unknown property, `id` 0 | `404`, `400` |
| 16, 17 | No token, invalid token | `401` |
