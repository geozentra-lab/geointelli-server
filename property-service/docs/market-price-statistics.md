# Market price and rent statistics — `GET /api/market-statistics/prices` (SCRUM-134)

Price section of a market summary (parent SCRUM-56). It summarizes the market evidence observations imported by
SCRUM-131 (`market_evidence_observations`, see `market-evidence-ingestion.md`) for one geography and one period.
Nothing is estimated here: every figure is a provider's own monthly value or a sum or comparison of them.

Rents come from the rent evidence imported by SCRUM-132 (`rent_evidence_observations`, see
`rent-evidence-ingestion.md`) and form a third block, `rents`, with its own rules (see [Rents](#rents)): rent
figures are often survey estimates covering several years, so the monthly rules of sales and listings would leave
them always empty.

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
| `source` | no | Market evidence provider (any case) to use for the `sales` and `listings` blocks |
| `rentSource` | no | Rent evidence provider (any case) to use for both rent blocks |

## Rules

| Rule | Detail |
|---|---|
| Geography | Exactly the `level` and `code` of the observations; a ZIP is never rolled up from or into a county |
| Period | With `from` and `to`: those days. Without: the 12 calendar months ending with the newest calendar month that has an `ACTUAL` observation of the requested `source`, or of a provider that may be chosen by default (`defaultPeriod: true`). Anchoring on the newest data, not on today, keeps a market whose provider publishes late from looking empty |
| Observations used | Those whose whole period lies inside the period (`period_start >= from` and `period_end <= to`) |
| Sales and listings never mixed | `sales` uses only `SALE` observations (recorded transactions), `listings` only `ASKING` observations (homes offered for sale). No figure combines both |
| Actual only | `ESTIMATE` observations are left out and counted in `estimatesExcluded` |
| Calendar months only | Only observations of exactly one calendar month (1st to last day) are months. Weekly, quarterly and 3-month figures (such as `COUNTY_APPRAISER_SALES_3M`, SCRUM-221) are left out and counted in `nonMonthlyExcluded`: read as months they would count the same sales several times |
| One provider per block | Providers count the same homes, so they are never added together. The block uses `source` when given, otherwise the provider with the most months (ties: alphabetical) among those that may be chosen by default. The other providers with actual monthly observations are listed in `otherSources` |
| Our recorded sales only when asked for | Our own monthly statistics of recorded deeds (`COUNTY_APPRAISER_SALES`, SCRUM-220) cover more months than a provider and reach the current, still incomplete month: chosen by the most-months rule they would push a provider's sales and listings aside. They are used only with `source=COUNTY_APPRAISER_SALES`, as in the area summary and the inventory and demand indicators (SCRUM-135). When they are the only data of a market, both blocks are `NO_DATA` by default and name them in `otherSources` and `statusReason` |

## Status of a block

| `status` | When | Figures |
|---|---|---|
| `AVAILABLE` | At least **3 months** and a sample of at least **10** | Filled |
| `INSUFFICIENT_DATA` | Fewer than 3 months, or a sample under 10, or the provider reports no sample | `null`; `months` and the sample are still reported; `statusReason` says which minimum is missed |
| `NO_DATA` | No actual observation of this kind for the geography and period (or from the requested `source`) | `null`; `statusReason` explains |

Sample size: `sales.saleCount` = recorded sales over the months used; `listings.activeListingCount` = active
listings in the newest month (summing monthly inventory would count the same homes several times). The minimums
are `MIN_MONTHS` and `MIN_SAMPLE` in `MarketPriceStatisticsService`.

Price figures use only the months whose own sample reaches 10 (recorded sales of the month, or active listings of
the month); the others still count in `saleCount` and are reported in `monthsUnderMinimumSample`. The latest sale
figures come from the newest such month, named in `latestMonthStart`: a month that is still being recorded (8 sales
in November for ZIP 33050 on RDS, against 23 to 25 before) never sets the latest price or the change. When no month
reaches 10 sales the block is `INSUFFICIENT_DATA`.

## Response

| Field | Meaning |
|---|---|
| `geographyLevel`, `geographyCode`, `geographyName` | The market; the name as the provider reports it |
| `periodFrom`, `periodTo`, `defaultPeriod` | The period used; `null` when the market has no actual data at all |
| `currency` | `USD` |
| `sales`, `listings` | The two blocks below |
| `rents` | `asking` and `achieved` rent blocks, see [Rents](#rents) |

Both blocks: `status`, `statusReason`, `source`, `sourceReleaseDate` (newest release among the months used),
`otherSources`, `months`, `estimatesExcluded`, `nonMonthlyExcluded`, `monthsUnderMinimumSample`, `firstPeriodStart`,
`latestPeriodEnd`.

| `sales` field | Meaning |
|---|---|
| `saleCount` | Sample size: recorded sales over the months used |
| `latestMonthStart`, `latestMonthSaleCount` | The newest month with at least 10 recorded sales, and its sales |
| `latestMedianSalePrice`, `latestMedianSalePricePerSqft` | Values of that month |
| `lowestMonthlyMedianSalePrice`, `highestMonthlyMedianSalePrice` | Lowest and highest monthly median among the months with at least 10 sales |
| `medianSalePriceChangePercent` | (newest − oldest monthly median) ÷ oldest × 100, one decimal, over the months with at least 10 sales; months without a median are skipped |

| `listings` field | Meaning |
|---|---|
| `activeListingCount` | Sample size: active listings in the newest month |
| `newListingCount` | New listings over the months used |
| `latestMedianAskingPrice`, `latestMedianAskingPricePerSqft`, `latestMedianDaysOnMarket` | Values of the newest month |
| `lowestMonthlyMedianAskingPrice`, `highestMonthlyMedianAskingPrice` | Lowest and highest monthly median asking price among the months with at least 10 active listings |
| `medianAskingPriceChangePercent` | Same formula as for sales, on asking prices, over the months with at least 10 active listings |

## Rents

Block `rents` has two sub-blocks, never combined:

| Sub-block | Rent evidence type | Meaning |
|---|---|---|
| `asking` | `ASKING` | Rents advertised by landlords (listings) |
| `achieved` | `ACHIEVED` | Rents actually paid by tenants (census gross rent, leases, registries) |

| Rule | Detail |
|---|---|
| Geography | Exactly the `level` and `code` asked. Rents imported per census tract (the Census ACS file) are **not** combined into a county or ZIP figure: a median of tract medians is not the area's median |
| Home sizes | Only figures for all sizes together (`bedrooms` empty). Per-bedroom figures are never added up; when only they exist the block is `NO_DATA` and says so |
| Observation used | One observation per sub-block: `ACTUAL` before `ESTIMATE`, then the newest (`period_end`), then the shortest period, then one published monthly. An estimate stays labelled in `observationKind` |
| Period | With `from` and `to`: only observations overlapping that period. Without them: the newest observation, whatever its date (a 5-year survey never fits in 12 months). The exact dates are always in `periodStart` / `periodEnd`. The rent period does not depend on the sales period: a market without sales still gets its rents |
| Provider | `rentSource` when given; otherwise the provider of the chosen observation. The other providers with figures for all sizes are listed in `otherSources` |
| Monthly amounts | An amount published per year (`ANNUAL`) is divided by 12 (two decimals) and marked `convertedFrom: ANNUAL`; `rentPeriod` is always `MONTHLY` |
| Status | `AVAILABLE` when an observation is found; `INSUFFICIENT_DATA` when the provider publishes a sample under **10** (`MIN_SAMPLE`; amounts are then null); `NO_DATA` when none exists. A survey without a sample count (Census) reports its margin of error instead |
| Change | `medianRentChangePercent` against the same provider, rent type and period length one year earlier, only for periods of a year or less; `previousMedianRent` and its dates are given. Overlapping multi-year surveys are not compared |

| Rent field | Meaning |
|---|---|
| `status`, `statusReason` | As for the other blocks |
| `source`, `otherSources`, `sourceDataset`, `sourceReleaseDate` | Provider, the others, its table or file, its publication date |
| `observationKind` | `ACTUAL` or `ESTIMATE` |
| `periodStart`, `periodEnd` | Exact dates the figures cover |
| `rentPeriod`, `convertedFrom`, `currency` | `MONTHLY`; `ANNUAL` when converted; currency of the amounts |
| `medianRent`, `medianRentMoe`, `averageRent`, `medianRentPerSqft` | Monthly amounts as published (or ÷ 12); the margin of error is the provider's |
| `sampleCount` | Listings, leases or survey units, when published |
| `previousMedianRent`, `previousPeriodStart`, `previousPeriodEnd`, `medianRentChangePercent` | One year earlier and the change in percent, one decimal |

Example (ZIP 33141 of the local test rows):

```json
"rents": {
  "asking": {
    "status": "AVAILABLE", "source": "TEST_134_RENT_A", "otherSources": ["TEST_134_RENT_B"],
    "observationKind": "ACTUAL", "periodStart": "2026-10-01", "periodEnd": "2026-10-31",
    "rentPeriod": "MONTHLY", "currency": "USD", "medianRent": 2800.00, "averageRent": 3000.00,
    "medianRentPerSqft": 2.90, "sampleCount": 95, "previousMedianRent": 2600.00,
    "previousPeriodStart": "2025-10-01", "previousPeriodEnd": "2025-10-31", "medianRentChangePercent": 7.7
  },
  "achieved": {
    "status": "AVAILABLE", "source": "TEST_134_RENT_C", "sourceDataset": "test survey 2019-2023 5-year",
    "observationKind": "ESTIMATE", "periodStart": "2019-01-01", "periodEnd": "2023-12-31",
    "rentPeriod": "MONTHLY", "currency": "USD", "medianRent": 2094.00, "medianRentMoe": 236.00,
    "sampleCount": null, "medianRentChangePercent": null
  }
}
```

Coverage today: the only rent source proposed is the Census ACS 5-year median gross rent per Florida census
tract (`rent-evidence-ingestion.md`, pending product-owner confirmation), and no asking-rent source is authorized.
So for a state, county or ZIP both rent blocks are `NO_DATA` until rent rows of that level are imported.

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
    "months": 12, "estimatesExcluded": 1, "nonMonthlyExcluded": 0, "monthsUnderMinimumSample": 0,
    "firstPeriodStart": "2025-11-01", "latestPeriodEnd": "2026-10-31",
    "saleCount": 426, "latestMonthStart": "2026-10-01", "latestMonthSaleCount": 41,
    "latestMedianSalePrice": 623000.00, "latestMedianSalePricePerSqft": 712.00,
    "lowestMonthlyMedianSalePrice": 590000.00, "highestMonthlyMedianSalePrice": 623000.00,
    "medianSalePriceChangePercent": 5.6
  },
  "listings": {
    "status": "AVAILABLE", "statusReason": null,
    "source": "TEST_134_PROVIDER_A", "sourceReleaseDate": "2026-11-10", "otherSources": ["SAMPLE_PROVIDER"],
    "months": 12, "estimatesExcluded": 0, "nonMonthlyExcluded": 0, "monthsUnderMinimumSample": 0,
    "firstPeriodStart": "2025-11-01", "latestPeriodEnd": "2026-10-31",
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

A market with no actual monthly observation (ZIP 33499, or FL where the only row is an estimate) answers both
blocks `NO_DATA` with `statusReason` `No actual calendar-month market evidence has been imported for this market
(estimates and weekly, quarterly or 3-month figures are not used)`, and `periodFrom` / `periodTo` `null`. A market
whose only monthly data are our recorded sales answers `NO_DATA` by default too, with `otherSources`
`["COUNTY_APPRAISER_SALES"]` and a `statusReason` saying they are used only when asked for with `source`.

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
| ZIP 33141 (no market evidence) and state `fl` (estimate only) | `200`, both blocks `NO_DATA` |
| Missing / invalid `level`, missing / invalid `code`, only `from`, inverted period, invalid date | `400` with the messages above |
| No token | `401` |

## Verification of the rents (local Docker, 2026-12-04)

Branch updated with master 50e7c04 (SCRUM-132 rent evidence and V60 included), run against the local Docker
database with Keycloak on `localhost:8090`. RDS was not used. Test rows: `docs/postman/samples/market-price-
statistics/test_data.sql` (sources `TEST_134_%`; **local test databases only**, the file deletes and re-inserts its
own rows), next to the SCRUM-131 and SCRUM-132 sample rows. The Postman collection now has 20 requests, **20 / 20
passed, 70 / 70 checks** (`password` and `adminPassword` set); the 14 earlier requests are unchanged and still pass.
Values below were also recomputed by hand.

| Case | Result |
|---|---|
| ZIP 33141 | `asking` `AVAILABLE`: `ACTUAL` 2026-10, 2,800 a month, sample 95, +7.7 % against 2,600 in 2025-10; the newer `ESTIMATE` of `TEST_134_RENT_B` is not used and listed in `otherSources`. `achieved` `AVAILABLE`: `ESTIMATE` 2019-01-01 to 2023-12-31, 2,094 ± 236, no change |
| ZIP 33142 | `achieved` published per year: 30,000 → 2,500 a month, ± 200, `convertedFrom: ANNUAL`, +4.2 % against 2,400 (28,800 ÷ 12); `asking` `NO_DATA` |
| ZIP 33143 | `asking` `INSUFFICIENT_DATA` (sample 6), no amount |
| ZIP 33144 | per-bedroom rents only → `asking` `NO_DATA`, "Only per-bedroom asking rents exist…" |
| ZIP 33141, `rentSource=test_134_rent_b` | `asking` from that provider (`ESTIMATE`, 2,900); `achieved` `NO_DATA` "from TEST_134_RENT_B" |
| ZIP 33141, `from=2025-01-01&to=2025-12-31` | `asking` 2025-10 (2,600); `achieved` `NO_DATA` (the 2019-2023 survey does not overlap 2025) |
| ZIP 33499 (nothing), state `fl` | Every block `NO_DATA`; for a ZIP or county the reason adds that census-tract rents are not combined |
| ZIP 33139 | Sales and listings unchanged; `asking` from the SCRUM-132 sample row (`SAMPLE_LISTINGS`, 3,200) |

## Review fixes (2026-12-11)

After SCRUM-220 and SCRUM-221 put our own recorded sales in `market_evidence_observations` (monthly rows
`COUNTY_APPRAISER_SALES` and 3-month rows `COUNTY_APPRAISER_SALES_3M`), the sales and listings blocks follow the
rules of the area summary and the inventory and demand indicators:

| Before | Now |
|---|---|
| The default period ended on the newest row of any source, so our recorded sales (newest, current month) moved it and could push a provider's listings out of the period (`NO_DATA`) | It ends on the newest calendar month of the requested `source`, or of a provider that may be chosen by default |
| Our recorded sales were chosen by default whenever they had the most months | Used only with `source=COUNTY_APPRAISER_SALES`; listed in `otherSources` otherwise |
| A 3-month window counted as a month: with `source=COUNTY_APPRAISER_SALES_3M`, 1,000 sales were reported as 2,400 | Only calendar months count; other periods are left out and counted in `nonMonthlyExcluded` |
| The latest price came from the newest month whatever its sample: ZIP 33050 on RDS would show 1,295,000 from 8 sales and +77.4 % | Price figures use months with at least 10 sales (or active listings) of their own: 1,100,000 from 23 sales (October), +50.7 % |

Unit tests: `MarketPriceStatisticsServiceImplTest` (14 tests, repositories mocked to answer like the real queries),
covering input checks, the default provider and period, recorded sales by request only, 3-month windows, estimates
and weekly rows, the month samples, listings and the rent rules.
