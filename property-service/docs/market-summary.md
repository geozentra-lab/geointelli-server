# Market summary — `GET /api/markets/{marketId}/summary` (SCRUM-136)

One call for the summary of a market (parent SCRUM-56): the price section of SCRUM-134
(`docs/market-price-statistics.md`) and the inventory and demand sections of SCRUM-135
(`docs/market-inventory-demand.md`), with the status, freshness and coverage of each section. The summary computes
no statistic: every figure, minimum and period rule stays in those two services, and their responses are returned
unchanged under `prices` and `inventoryDemand`.

## Who may call it

Any signed-in account, whatever its role, as for `GET /api/market-statistics/prices`. No token: `401`. A market
describes no user and no property, so there is no ownership check: every account reads the same summary. Only the
summary route is opened under `/api/markets` (`SecurityConfig`, `GET /api/markets/*/summary`); any other path or method
there is refused (`403` when signed in).

## Request

| Parameter | Where | Required | Rule |
|---|---|---|---|
| `marketId` | path | yes | Level and code joined by a hyphen: `STATE-FL`, `COUNTY-12086` (county FIPS) or `ZIP-33139`. The level is case-insensitive (`zip-33139` works); a five-digit code alone is refused because a county FIPS and a ZIP look the same |
| `from`, `to` | query | no | `yyyy-MM-dd`, both or neither. Without them each section uses its service's default period: the 12 months ending with the newest month that has data |
| `source` | query | no | Market evidence provider for sales, listings, inventory and demand, as in SCRUM-134 and SCRUM-135 |
| `rentSource` | query | no | Rent provider for both rent sections, as in SCRUM-134 |

The level is checked by the summary; the code, the period and the sources by the statistic services, with their own
messages.

## Response

| Field | Meaning |
|---|---|
| `marketId` | The market, normalised: `ZIP-33139` |
| `geographyLevel`, `geographyCode`, `geographyName` | The geography; the name when a provider reports it, else null |
| `requestedFrom`, `requestedTo` | The period asked for; null for the default period |
| `status` | `COMPLETE`, `PARTIAL`, `INSUFFICIENT_DATA` or `NO_DATA` (below) |
| `sections` | One line per section, always six, in this order: `SALES`, `LISTINGS`, `ASKING_RENTS`, `ACHIEVED_RENTS`, `INVENTORY`, `DEMAND` |
| `prices` | The response of `GET /api/market-statistics/prices`, unchanged |
| `inventoryDemand` | The response of `GET /api/market-statistics/inventory-demand`, unchanged |
| `generatedAt` | When the summary was built (UTC) |
| `note` | How the summary is built |

### A section line

| Field | SALES, LISTINGS | ASKING_RENTS, ACHIEVED_RENTS | INVENTORY, DEMAND |
|---|---|---|---|
| `status` | the block's status | the rent block's status | computed from the indicators (below) |
| `statusReason` | the block's reason | the rent block's reason | the indicators without a value, with their status |
| `source` | provider of the block | provider of the observation | provider of the indicators |
| Freshness: `sourceReleaseDate` | release date of the newest observation used | publication date | null (not given by SCRUM-135) |
| Freshness: `latestDataDate` | end of the newest month used | last day the rent covers | newest end date of an indicator with a value |
| Coverage: `periodFrom`, `periodTo` | the period of the price section | the dates the rent covers | the period of the indicators |
| Coverage: `monthsWithData` / `monthsInPeriod` | months used / calendar months of the period | null | null |
| Coverage: `availableIndicators` / `totalIndicators` | null | null | indicators with a value / indicators |

A field that cannot be known is null, never zero. `monthsWithData` is a count of the months used: 0 when the
service used none.

### Statuses

Section (sales, listings and rents keep their service's status):

| Status | When |
|---|---|
| `AVAILABLE` | The section meets its service's minimum; inventory and demand: every indicator has a value |
| `PARTIAL` | Inventory and demand only: some indicators have a value, others not |
| `INSUFFICIENT_DATA` | Evidence exists but under the minimum (for example 2 months, at least 3 needed) |
| `NO_DATA` | Nothing imported for this section, market and period |

Summary:

| Status | When |
|---|---|
| `COMPLETE` | Every section is `AVAILABLE` |
| `PARTIAL` | At least one section is `AVAILABLE` or `PARTIAL`, and not all are `AVAILABLE` |
| `INSUFFICIENT_DATA` | No section can be shown, but some have evidence under their minimum |
| `NO_DATA` | No section has any evidence |

Demand for a ZIP or a state has no population, migration or employment figures (published per county), so a ZIP or
state summary is at best `PARTIAL`; a county can be `COMPLETE`.

## Rules kept from the statistic services

* Recorded sales (`SALES`) and listing prices (`LISTINGS`) are separate sections and are never combined.
* Missing listings are not read as an empty market or as high demand: inventory and demand indicators without
  evidence are `NO_DATA`, not zero (SCRUM-135). Demand measures without a source are listed in
  `inventoryDemand.omittedMeasures`.
* Our own recorded-sales statistics (`COUNTY_APPRAISER_SALES`) are used only when named with `source`.

## Examples

The examples below are shortened (`prices` and `inventoryDemand` cut, some section fields left out); the values are
illustrative.

### Partial

A ZIP with listings over 12 months but only 2 months of recorded sales and no asking rent:

```json
{
  "marketId": "ZIP-33140", "geographyLevel": "ZIP", "geographyCode": "33140", "geographyName": "Miami Beach",
  "requestedFrom": null, "requestedTo": null,
  "status": "PARTIAL",
  "sections": [
    { "section": "SALES", "status": "INSUFFICIENT_DATA", "statusReason": "2 months of data, at least 3 are needed",
      "source": "TEST_134_PROVIDER_A", "latestDataDate": "2026-10-31", "periodFrom": "2025-11-01",
      "periodTo": "2026-10-31", "monthsWithData": 2, "monthsInPeriod": 12 },
    { "section": "LISTINGS", "status": "AVAILABLE", "source": "TEST_134_PROVIDER_A",
      "sourceReleaseDate": "2026-11-05", "latestDataDate": "2026-10-31", "monthsWithData": 12, "monthsInPeriod": 12 },
    { "section": "ASKING_RENTS", "status": "NO_DATA", "statusReason": "No asking rent observation for this market" },
    { "section": "ACHIEVED_RENTS", "status": "AVAILABLE", "source": "US_CENSUS_ACS",
      "sourceReleaseDate": "2024-12-12", "latestDataDate": "2023-12-31", "periodFrom": "2019-01-01",
      "periodTo": "2023-12-31" },
    { "section": "INVENTORY", "status": "PARTIAL",
      "statusReason": "Without a value: MONTHS_OF_SUPPLY INSUFFICIENT_DATA", "availableIndicators": 5,
      "totalIndicators": 6 },
    { "section": "DEMAND", "status": "PARTIAL",
      "statusReason": "Without a value: RECORDED_SALES_CHANGE INSUFFICIENT_DATA, POPULATION_CHANGE NO_DATA, NET_MIGRATION NO_DATA, EMPLOYMENT_CHANGE NO_DATA",
      "availableIndicators": 3, "totalIndicators": 7 }
  ],
  "prices": { "...": "GET /api/market-statistics/prices" },
  "inventoryDemand": { "...": "GET /api/market-statistics/inventory-demand" },
  "generatedAt": "2026-12-11T10:15:30Z"
}
```

### Empty

A ZIP with nothing imported, default period: every section `NO_DATA` with its reason, no period and no coverage.

```json
{
  "marketId": "ZIP-33499", "geographyLevel": "ZIP", "geographyCode": "33499", "geographyName": null,
  "status": "NO_DATA",
  "sections": [
    { "section": "SALES", "status": "NO_DATA", "statusReason": "No actual monthly observation for this market",
      "periodFrom": null, "periodTo": null, "monthsWithData": 0, "monthsInPeriod": null },
    { "section": "LISTINGS", "status": "NO_DATA", "...": "..." },
    { "section": "ASKING_RENTS", "status": "NO_DATA", "...": "..." },
    { "section": "ACHIEVED_RENTS", "status": "NO_DATA", "...": "..." },
    { "section": "INVENTORY", "status": "NO_DATA", "statusReason": "Without a value: ACTIVE_LISTINGS NO_DATA, ...",
      "availableIndicators": 0, "totalIndicators": 6 },
    { "section": "DEMAND", "status": "NO_DATA", "...": "..." }
  ]
}
```

## Errors

| Case | Answer |
|---|---|
| `marketId` without a level (`12086`), with an unknown level (`TOWN-33139`) or without a code (`ZIP-`) | `400` `marketId must be the level and the code joined by a hyphen: STATE-FL, COUNTY-12086 or ZIP-33139` |
| Code not fitting the level (`ZIP-3313`) | `400`, the message of the statistic service |
| Only one of `from` and `to`, or `to` before `from` | `400`, the message of the statistic service |
| Date not `yyyy-MM-dd` | `400` |
| No or invalid token | `401` |
| Another path or method under `/api/markets` (for example `/trends`) | `403` when signed in, `401` without a token |

Errors use the format of `docs/error-responses.md`.

## Code

| Layer | Files |
|---|---|
| Controller | `MarketSummaryController` (`GET /api/markets/{marketId}/summary`) |
| Service | `MarketSummaryService`, `MarketSummaryServiceImpl`: reads the market id, calls `MarketPriceStatisticsService` and `MarketInventoryDemandService`, builds the section lines and the status; not transactional (each statistic service reads in its own read-only transaction) |
| DTO | `MarketSummaryDTO` (with `SectionDTO`) |
| Security | `SecurityConfig`: `GET /api/markets/*/summary` for any signed-in account |

## Verification

**Automated:** `MarketSummaryServiceImplTest` (market id read and refused before any service call, same inputs to
both services, service errors kept, COMPLETE, PARTIAL, INSUFFICIENT_DATA, NO_DATA, sections copied from the services,
a missing block is NO_DATA), `MarketSummaryControllerTest` (binding, default period, 400), `SecurityPolicyTest`
(401 without a token, 200 signed in, other paths under `/api/markets` refused).

**Manual (Postman):** `docs/postman/SCRUM-136-market-summary.postman_collection.json`, 18 requests, with the
SCRUM-134 test rows (`docs/postman/samples/market-price-statistics/test_data.sql`, local test databases only):
success with the default and a given period, partial and empty markets, rents, a county read by an admin, a state,
six invalid inputs, no token and a refused path. Not yet run against a server.
