# Market price statistics — `GET /api/market-statistics/prices` (SCRUM-134)

Price section of a market summary (parent SCRUM-56). It summarizes the market evidence observations imported by
SCRUM-131 (`market_evidence_observations`, see `market-evidence-ingestion.md`) for one geography and one period.
Nothing is estimated here: every figure is a provider's own monthly value or a sum or comparison of them.

**Rents are not included yet.** They come from the rent evidence of SCRUM-132, which is not on master yet; they
will be a third block, `rents`, of this response, built with the same rules.

## Who may call it

| Caller | Result |
|---|---|
| Any authenticated user (any role) | `200` |
| No token | `401` |

The data describes a market (a state, a county or a ZIP code), never a user or a property, so there is no
ownership check. Access comes from `SecurityConfig` (`GET /api/market-statistics/**` needs a valid token). Only
`GET` is open; other methods answer `403`.

## Request

| Parameter | Required | Meaning |
|---|---|---|
| `level` | yes | `STATE`, `COUNTY` or `ZIP` |
| `code` | yes | Two-letter state (`FL`, any case), five-digit county FIPS (`12086`) or five-digit ZIP (`33139`) |
| `from`, `to` | both or neither | Period, `yyyy-MM-dd`, inclusive |
| `source` | no | Provider code (any case) to use for both blocks |

## Rules

| Rule | Detail |
|---|---|
| Geography | Exactly the `level` and `code` of the observations; a ZIP is never rolled up from or into a county |
| Period | With `from` and `to`: those days. Without: the 12 calendar months ending with the newest month that has an `ACTUAL` observation for the geography (`defaultPeriod: true`). Anchoring on the newest data, not on today, keeps a market whose provider publishes late from looking empty |
| Observations used | Those whose whole period lies inside the period (`period_start >= from` and `period_end <= to`) |
| Sales and listings never mixed | `sales` uses only `SALE` observations (recorded transactions), `listings` only `ASKING` observations (homes offered for sale). No figure combines both |
| Actual only | `ESTIMATE` observations are left out and counted in `estimatesExcluded` |
| One provider per block | Providers count the same homes, so they are never added together. The block uses `source` when given, otherwise the provider with the most months (ties: alphabetical). The other providers with actual observations are listed in `otherSources` |
| One observation per month | When a provider has several periods starting the same day, the shortest one is used |

## Status of a block

| `status` | When | Figures |
|---|---|---|
| `AVAILABLE` | At least **3 months** and a sample of at least **10** | Filled |
| `INSUFFICIENT_DATA` | Fewer than 3 months, or a sample under 10, or the provider reports no sample | `null`; `months` and the sample are still reported; `statusReason` says which minimum is missed |
| `NO_DATA` | No actual observation of this kind for the geography and period (or from the requested `source`) | `null`; `statusReason` explains |

Sample size: `sales.saleCount` = recorded sales over the months used; `listings.activeListingCount` = active
listings in the newest month (summing monthly inventory would count the same homes several times). The minimums
are `MIN_MONTHS` and `MIN_SAMPLE` in `MarketPriceStatisticsService`.

## Response

| Field | Meaning |
|---|---|
| `geographyLevel`, `geographyCode`, `geographyName` | The market; the name as the provider reports it |
| `periodFrom`, `periodTo`, `defaultPeriod` | The period used; `null` when the market has no actual data at all |
| `currency` | `USD` |
| `sales`, `listings` | The two blocks below |

Both blocks: `status`, `statusReason`, `source`, `sourceReleaseDate` (newest release among the months used),
`otherSources`, `months`, `estimatesExcluded`, `firstPeriodStart`, `latestPeriodEnd`.

| `sales` field | Meaning |
|---|---|
| `saleCount` | Sample size: recorded sales over the months used |
| `latestMedianSalePrice`, `latestMedianSalePricePerSqft` | Values of the newest month |
| `lowestMonthlyMedianSalePrice`, `highestMonthlyMedianSalePrice` | Lowest and highest monthly median in the period |
| `medianSalePriceChangePercent` | (newest − oldest monthly median) ÷ oldest × 100, one decimal; months without a median are skipped |

| `listings` field | Meaning |
|---|---|
| `activeListingCount` | Sample size: active listings in the newest month |
| `newListingCount` | New listings over the months used |
| `latestMedianAskingPrice`, `latestMedianAskingPricePerSqft`, `latestMedianDaysOnMarket` | Values of the newest month |
| `lowestMonthlyMedianAskingPrice`, `highestMonthlyMedianAskingPrice` | Lowest and highest monthly median asking price |
| `medianAskingPriceChangePercent` | Same formula as for sales, on asking prices |

## Errors

| Case | Answer |
|---|---|
| `level` missing | `400` `level is required` |
| `level` not STATE, COUNTY or ZIP | `400` `level: invalid value` |
| `code` missing | `400` `code is required` |
| `code` does not fit the level | `400` `code: a ZIP market needs a five-digit ZIP code` (and the STATE and COUNTY equivalents) |
| Only one of `from` and `to` | `400` `Give both from and to, or neither for the last 12 months with data` |
| `to` before `from` | `400` `to must not be before from` |
| Date not `yyyy-MM-dd` | `400` `from: invalid value` |
| No token | `401` |

A market without data is not an error: it answers `200` with `NO_DATA` blocks.

## Example: available

ZIP 33139 on the local verification database, default period (12 months of `TEST_134_PROVIDER_A`, plus two
months of `SAMPLE_PROVIDER` and one quarterly estimate that are not used).

```json
{
  "geographyLevel": "ZIP", "geographyCode": "33139", "geographyName": "Miami Beach",
  "periodFrom": "2025-11-01", "periodTo": "2026-10-31", "defaultPeriod": true, "currency": "USD",
  "sales": {
    "status": "AVAILABLE", "statusReason": null,
    "source": "TEST_134_PROVIDER_A", "sourceReleaseDate": "2026-11-10", "otherSources": ["SAMPLE_PROVIDER"],
    "months": 12, "estimatesExcluded": 1, "firstPeriodStart": "2025-11-01", "latestPeriodEnd": "2026-10-31",
    "saleCount": 426, "latestMedianSalePrice": 623000.00, "latestMedianSalePricePerSqft": 712.00,
    "lowestMonthlyMedianSalePrice": 590000.00, "highestMonthlyMedianSalePrice": 623000.00,
    "medianSalePriceChangePercent": 5.6
  },
  "listings": {
    "status": "AVAILABLE", "statusReason": null,
    "source": "TEST_134_PROVIDER_A", "sourceReleaseDate": "2026-11-10", "otherSources": ["SAMPLE_PROVIDER"],
    "months": 12, "estimatesExcluded": 0, "firstPeriodStart": "2025-11-01", "latestPeriodEnd": "2026-10-31",
    "activeListingCount": 256, "newListingCount": 1146, "latestMedianAskingPrice": 688500.00,
    "latestMedianAskingPricePerSqft": 769.00, "lowestMonthlyMedianAskingPrice": 688500.00,
    "highestMonthlyMedianAskingPrice": 705000.00, "medianAskingPriceChangePercent": -2.3,
    "latestMedianDaysOnMarket": 61.0
  }
}
```

## Example: insufficient data

ZIP 33140: two months of sales, and three months of listings with only 6 active listings (null figures omitted).

```json
{
  "geographyLevel": "ZIP", "geographyCode": "33140", "periodFrom": "2025-11-01", "periodTo": "2026-10-31",
  "sales": {
    "status": "INSUFFICIENT_DATA", "statusReason": "2 months of data, at least 3 are needed",
    "source": "TEST_134_PROVIDER_A", "months": 2, "saleCount": 53, "latestMedianSalePrice": null
  },
  "listings": {
    "status": "INSUFFICIENT_DATA", "statusReason": "6 active listings in the newest month, at least 10 are needed",
    "source": "TEST_134_PROVIDER_A", "months": 3, "activeListingCount": 6, "latestMedianAskingPrice": null
  }
}
```

A market with no actual observation (ZIP 33141, or FL where the only row is an estimate) answers both blocks
`NO_DATA` with `statusReason` `No actual market evidence has been imported for this market (estimates are not
used)`, and `periodFrom` / `periodTo` `null`.

## Verification (local Docker, 2026-11-30)

Run against a local PostgreSQL copy of the schema on master f6520b5 (V50 and V53 applied by hand), with Keycloak
on `localhost:8090` (normal user `lic_user_a`, admin `lic_admin`). RDS was not used. Test observations were
inserted with source `TEST_134_PROVIDER_A` next to the SCRUM-131 sample rows (`SAMPLE_PROVIDER`).
Postman collection: `docs/postman/SCRUM-134-market-price-statistics.postman_collection.json` (14 requests, 14 / 14
passed; set `password` and `adminPassword` before running). The available and insufficient answers are saved as
examples on its request 03.

| Case | Result |
|---|---|
| ZIP 33139, default period | `200`, both blocks `AVAILABLE`, 12 months; 426 sales, +5.6 %; asking −2.3 %; estimate excluded; `SAMPLE_PROVIDER` in `otherSources` |
| ZIP 33139, `from=2026-01-01&to=2026-06-30` | `200`, 6 months, 207 sales, +2.5 % |
| ZIP 33139, `source=sample_provider` | `200`, that provider only, 2 months → `INSUFFICIENT_DATA` |
| ZIP 33140 | `200`, sales `INSUFFICIENT_DATA` (2 months), listings `INSUFFICIENT_DATA` (6 listings) |
| County 12086, read by the admin | `200`, sales `INSUFFICIENT_DATA` (1 month), listings `NO_DATA` |
| ZIP 33141 (nothing) and state `fl` (estimate only) | `200`, both blocks `NO_DATA` |
| Missing / invalid `level`, missing / invalid `code`, only `from`, inverted period, invalid date | `400` with the messages above |
| No token | `401` |
