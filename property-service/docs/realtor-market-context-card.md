# Realtor dashboard, market and comparable context card — `GET /api/dashboards/realtor/market-context`

Ticket SCRUM-111 (parent SCRUM-86 "Deliver realtor dashboard"). For each property a realtor is working on, the card
answers two questions:

- **How is the market?** The market summary of the property's county (SCRUM-136, `docs/market-summary.md`), unchanged.
- **Are there comparable sales?** The status of `GET /api/properties/id/{propertyId}/comparables` and a link to it.

The card computes no statistic. It is one tile of the realtor dashboard; SCRUM-112 composes it with the others.

Authentication: `Authorization: Bearer <token>` with the role `realtor` or `admin`. The user is taken from the token, so
a caller, admin included, only ever sees the properties of their own records.

## Which properties

1. the properties of the caller's **open deals** (`PROSPECT`, `VIEWING`, `OFFER`, `UNDER_CONTRACT`), newest first;
2. then those of the caller's **open leads** (`NEW`, `CONTACTED`, `QUALIFIED`) that have a property, newest first.

A property appears once, with its newest open deal, or its newest open lead when it has no open deal. Closed,
cancelled, converted and lost records are left out.

## Request

| Part | Name | Type | Required | Meaning |
|---|---|---|---|---|
| query | `limit` | integer | no | 1 to 5, default 3: maximum number of properties (each one runs a comparable search) |
| query | `propertyId` | positive integer | no | show only this property; it must be in one of **my** open deals or leads |

The market period, the providers and the comparable search are the defaults of their own endpoints. For other values,
follow the links.

## Response

`200 OK` with:

| Field | Meaning |
|---|---|
| `scope` | always `CURRENT_USER` |
| `generatedAt` | server time at which the card was built |
| `status` | `OK` when at least one property is shown; `UNAVAILABLE` when there is none; `ERROR` is reserved for SCRUM-112 |
| `unavailableReason`, `error` | `NO_ACTIVE_PROPERTY` and the same reason as a sentence; `null` when `status` is `OK` |
| `limit` | the limit applied |
| `activePropertyCount` | different properties in my open deals and leads, before `limit` and `propertyId` |
| `properties` | the properties shown (below) |
| `markets` | the markets of those properties, **one entry per county**; join on `countyId` |
| `note` | how to read the periods |

Each of `properties`:

| Field | Meaning |
|---|---|
| `propertyId`, `address`, `city`, `zip` | the property; address fields are `null` when unknown |
| `source`, `recordId`, `stage`, `recordLink` | the `DEAL` or `LEAD` that makes the property relevant, its stage and its detail |
| `countyId` | its county; `null` when it has none |
| `marketUnavailableReason` | why there is no market figure (below); `null` when `markets` has its summary |
| `comparables.status` | `COMPARABLES_FOUND`, `INSUFFICIENT_DATA` or `UNAVAILABLE` (the search could not be read) |
| `comparables.unavailableReason` | why it is `UNAVAILABLE`: `TIME_BUDGET_EXCEEDED`, `TIMED_OUT` or `TEMPORARY_ERROR` (below); `null` otherwise |
| `comparables.foundCount`, `minimumCount` | eligible sales found (`consideredCandidates` of the endpoint), and sales needed for `COMPARABLES_FOUND` |
| `comparables.moreMayExist` | `true` when the search stopped at its maximum of 100 |
| `comparables.saleDateFrom`, `saleDateTo` | sale dates searched |
| `comparables.warnings`, `link` | limits of the evidence, and the ranked sales |

Each of `markets`: `countyId`, `countyName`, `stateCode`, `marketId`, `status` (`OK` or `UNAVAILABLE`),
`unavailableReason` (below), `periodFrom` and `periodTo` (the period of the sales and listings, or of the inventory and
demand when there is none), `latestDataDate` (newest day covered by the data of any section), `link` and `summary`.

### Missing evidence

Nothing is replaced by zero or guessed. A property with missing evidence stays in the card.

| Value | Where | Meaning |
|---|---|---|
| `NO_COUNTY` | property | the property has no county; nothing for it in `markets` |
| `MARKET_NOT_SUPPORTED` | property and market | the county has no FIPS code; `marketId` and `link` are `null` |
| `NO_MARKET_DATA` | property and market | no evidence was imported for the county |
| `INSUFFICIENT_DATA` | comparables | fewer eligible sales than `minimumCount` |
| `UNAVAILABLE` | comparables | the sales could not be read (`unavailableReason` below); every figure is `null`, the rest of the card is kept |

Any market evidence gives an `OK` market, even when it is too thin for a figure: `summary.status` (`COMPLETE`,
`PARTIAL` or `INSUFFICIENT_DATA`) and `summary.sections` say what is missing. Read `summary.status` before showing
figures.

### Time budget

A card must answer before its client gives up, and each comparable search can be slow. The market and comparables
reads of one card therefore share a time budget, **10 seconds** by default, counted from the start of the request
(setting `realtor-dashboard.market-context.time-budget-seconds`, environment variable
`REALTOR_DASHBOARD_MARKET_CONTEXT_TIME_BUDGET_SECONDS`). Markets are read first, as they are cheap, then the
comparables property by property. A read that cannot be completed in the budget, or that meets a temporary database
error, makes only its market or its comparables `UNAVAILABLE`, with one of these reasons; the rest of the card is kept
and the response is still `200 OK`:

| `unavailableReason` | Where | Meaning |
|---|---|---|
| `TIME_BUDGET_EXCEEDED` | property, market and comparables | not read: less than a second of the budget was left |
| `TIMED_OUT` | property, market and comparables | the read was stopped when the budget ran out |
| `TEMPORARY_ERROR` | property, market and comparables | a temporary database error (a lock, a busy resource) stopped the read |

Reading the card again later, or following the `link`, may then work. For a property, the reason is in
`marketUnavailableReason` (its market) or `comparables.unavailableReason`.

Each read runs in a read-only transaction of its own whose timeout is the time left in the budget, rounded up to whole
seconds; the transactions of the market and comparables services join it, so the JDBC query timeout stops a slow query.
As these timeouts are whole seconds, a card can take about a second more than its budget. Reads run one after the
other, never in parallel, so one card uses one database connection at a time.

Any other error (for example a query that no longer matches the schema) is not hidden as `UNAVAILABLE`: the request
fails with a `500` (below) and the server log has the stack trace.

### Periods

Market periods and the comparable sale window are different ranges (by default the last 12 months with data, and the
last 24 months). Two counties can also have different periods. Each one keeps its own dates and the card gives no figure
that combines them. The rent sections of a summary have their own dates too.

### Example

Figures are invented; `summary` and `warnings` are shortened.

```json
{
  "scope": "CURRENT_USER",
  "generatedAt": "2026-12-14T10:30:00",
  "status": "OK",
  "unavailableReason": null,
  "error": null,
  "limit": 3,
  "activePropertyCount": 2,
  "properties": [
    {
      "propertyId": 1201, "address": "120 NW 5th St", "city": "Miami", "zip": "33128",
      "source": "DEAL", "recordId": 12, "stage": "OFFER", "recordLink": "/api/transactions/12",
      "countyId": 1, "marketUnavailableReason": null,
      "comparables": {
        "status": "COMPARABLES_FOUND", "unavailableReason": null, "foundCount": 14, "minimumCount": 3,
        "moreMayExist": false,
        "saleDateFrom": "2024-12-14", "saleDateTo": "2026-12-14",
        "warnings": ["Similarity scores are rule-based points, not a valuation, probability or appraisal confidence."],
        "link": "/api/properties/id/1201/comparables"
      }
    },
    {
      "propertyId": 3405, "address": "88 Ocean Blvd", "city": "Palm Beach", "zip": "33480",
      "source": "LEAD", "recordId": 7, "stage": "CONTACTED", "recordLink": "/api/leads/7",
      "countyId": 2, "marketUnavailableReason": "NO_MARKET_DATA",
      "comparables": {
        "status": "INSUFFICIENT_DATA", "unavailableReason": null, "foundCount": 1, "minimumCount": 3,
        "moreMayExist": false,
        "saleDateFrom": "2024-12-14", "saleDateTo": "2026-12-14",
        "warnings": ["Fewer than three eligible properties were found. Do not treat this as a supported valuation."],
        "link": "/api/properties/id/3405/comparables"
      }
    }
  ],
  "markets": [
    {
      "countyId": 1, "countyName": "Miami-Dade", "stateCode": "FL", "marketId": "COUNTY-12086",
      "status": "OK", "unavailableReason": null,
      "periodFrom": "2025-11-01", "periodTo": "2026-10-31", "latestDataDate": "2026-10-31",
      "link": "/api/markets/COUNTY-12086/summary",
      "summary": { "marketId": "COUNTY-12086", "status": "PARTIAL" }
    },
    {
      "countyId": 2, "countyName": "Palm Beach", "stateCode": "FL", "marketId": "COUNTY-12099",
      "status": "UNAVAILABLE", "unavailableReason": "NO_MARKET_DATA",
      "periodFrom": null, "periodTo": null, "latestDataDate": null,
      "link": "/api/markets/COUNTY-12099/summary", "summary": null
    }
  ],
  "note": "Each market keeps its own period (periodFrom, periodTo); comparable sales are searched over another one (saleDateFrom, saleDateTo). Compare dates before comparing figures: the card combines neither periods nor counties."
}
```

No open deal or lead with a property:

```json
{
  "scope": "CURRENT_USER", "generatedAt": "2026-12-14T10:30:00",
  "status": "UNAVAILABLE", "unavailableReason": "NO_ACTIVE_PROPERTY",
  "error": "No open deal or lead with a property",
  "limit": 3, "activePropertyCount": 0, "properties": [], "markets": [], "note": "..."
}
```

## Errors

| Case | Status | `message` |
|---|---|---|
| no or invalid token | `401` | |
| neither `realtor` nor `admin` | `403` | |
| `limit` outside 1 to 5 | `400` | `limit must be between 1 and 5, got 6` |
| `propertyId` below 1 | `400` | `propertyId must be positive, got 0` |
| `limit` or `propertyId` not a number | `400` | `limit: invalid value` |
| `propertyId` in none of my open deals and leads, whether or not the property exists | `404` | `Property not found in your open deals and leads` |
| database error that is neither a timeout nor temporary | `500` | `Something went wrong. Reference: …`; the log has the same reference and the stack trace |

Errors use the format of `docs/error-responses.md`.

## Implementation

`RealtorDashboardMarketContextController` → `RealtorDashboardMarketContextService`
(`RealtorDashboardMarketContextServiceImpl`) → `CrmTransactionRepository.findActiveProperties(caller)` for the
properties, then `MarketSummaryService.getSummary` once per county and `ComparableService.findComparables` once per
property. The card itself is not transactional: each market and each comparable search runs in its own read-only
transaction, limited by the time budget, so one that fails does not cancel the rest. It must not be called inside a
transaction, whose timeout would replace the budget. The open stages given to `findActiveProperties` come from
`CrmTransactionStage.isOpen()` and `LeadStage.isOpen()` (a stage that can still change). DTO:
`RealtorMarketContextCardDTO`. No schema change, and no new security rule: `/api/dashboards/realtor/**` already needs
the role `realtor` or `admin`.

## Verification

**Automated:** `RealtorDashboardMarketContextServiceImplTest` (including the time budget on a test clock, and which
errors become `UNAVAILABLE`), `RealtorDashboardMarketContextControllerTest`, `CrmTransactionRepositoryTest` (open
stages) and `SecurityPolicyTest` (401 and 403) mock the database. `RealtorMarketContextDatabaseTest` runs
`findActiveProperties` on PostgreSQL (owner filter, open stages, one row per property, order, address and county) and
checks that the budget stops slow queries through JPA and through a JdbcTemplate. It is opt-in, like the other
`*DatabaseTest` classes: it needs `ENVIRONMENTAL_TEST_DB_URL` (a local database whose name ends with `_test`),
`DB_USER` and `DB_PASSWORD`, and works in a schema of its own that it drops afterwards.

**Manual (Postman):** `docs/postman/SCRUM-111-realtor-market-context.postman_collection.json`, 31 requests. It needs:

- users A and B with the role `realtor`, and a third user without it; B has no open deal or lead;
- `propertyId`, a property of a county with market evidence (`dataFips`; the SCRUM-135 test rows give Palm Beach,
  12099, local test databases only), and `leadPropertyId`, any other property. Neither is in an open deal or lead of A.

```sql
SELECT p.id FROM properties p JOIN counties c ON c.id = p.county_id WHERE c.fips_code = '12099' LIMIT 2;
```

The collection creates a client, a deal and two leads for A, then cancels the deal and closes the leads. These records
cannot be deleted through the API and stay in the local database. Not yet run against a server.
