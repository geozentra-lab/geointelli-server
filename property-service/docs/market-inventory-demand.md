# Market inventory and demand indicators (SCRUM-135)

Story SCRUM-135, part of SCRUM-56 (market outputs). It answers two questions about one market (a state, a county or
a ZIP code):

- **Inventory:** how much is on the market, and how fast it goes.
- **Demand:** how much buyers actually take from the market, and, for a county, the people behind it.

Nothing is imported or stored here: the indicators are computed on each request from the evidence of SCRUM-55:

| Evidence | Table | Used for |
|---|---|---|
| Market evidence (SCRUM-131) | `market_evidence_observations` | Every inventory indicator, recorded sales and absorption |
| Economic indicators (SCRUM-133) | `economic_indicator_observations` | Population change, net migration and employment change of a county |

There is no migration. Rent evidence (SCRUM-132) is not used: it is not on master yet (see the omitted measures).

## Endpoint

`GET /api/market-statistics/inventory-demand`

Any signed-in user (valid Keycloak token). There is **no ownership check**: the figures describe a market, not a
user's property, file or organization, so every signed-in user may read every market.

| Parameter | Required | Meaning |
|---|---|---|
| `level` | yes | `STATE`, `COUNTY` or `ZIP` (upper case) |
| `code` | yes | Two-letter state (`fl` is accepted for `FL`), five-digit county FIPS (`12086`) or five-digit ZIP (`33139`) |
| `from`, `to` | no | `yyyy-MM-dd`, both or neither. Only observations whose whole period lies inside the window are used. Without them, the period is the 12 calendar months ending with the newest calendar month that has an actual observation for the market (of `source`, when given; without it our recorded sales, `COUNTY_APPRAISER_SALES`, do not count). |
| `source` | no | Market evidence provider to use (case-insensitive). Without it, the provider with the most calendar months in the period; our recorded sales (`COUNTY_APPRAISER_SALES`, SCRUM-220, see [recorded-sale-prices.md](recorded-sale-prices.md)) are used only when named here. Their 3-month rows (`COUNTY_APPRAISER_SALES_3M`, SCRUM-221) never count: these indicators read calendar months only. |

Errors:

| Case | Answer |
|---|---|
| Unknown `level`, invalid date | `400` `level: invalid value` / `from: invalid value` |
| Missing `code`, or a code that does not fit the level | `400` naming the rule, e.g. `code: a ZIP market needs a five-digit ZIP code` |
| Only one of `from` and `to` | `400` `Give both from and to, or neither for the last 12 months with data` |
| `to` before `from` | `400` `to must not be before from` |
| No token or an invalid token | `401` |
| A market with nothing imported | `200`, every indicator `NO_DATA` (never `404`) |

## Response

```json
{
  "geographyLevel": "COUNTY", "geographyCode": "12099", "geographyName": "Palm Beach",
  "periodFrom": "2025-11-01", "periodTo": "2026-10-31", "defaultPeriod": true,
  "source": "TEST_135_A", "otherSources": ["TEST_135_B"], "estimatesExcluded": 1, "nonMonthlyExcluded": 0,
  "inventory": [
    {
      "code": "MONTHS_OF_SUPPLY", "name": "Months of supply",
      "definition": "Active listings of the newest month divided by the average monthly recorded sales of the period: ...",
      "unit": "MONTHS", "period": "NEWEST_MONTH", "periodStart": "2026-10-01", "periodEnd": "2026-10-31",
      "value": 3.5, "previousValue": null, "previousPeriodStart": null, "previousPeriodEnd": null,
      "status": "AVAILABLE", "statusReason": null, "source": "TEST_135_A", "observations": 12
    }
  ],
  "demand": [ ... ],
  "omittedMeasures": [
    { "code": "PENDING_SALES", "name": "Pending sales (homes under contract)", "reason": "No authorized source ..." }
  ]
}
```

(The values above come from the local test data, not from a real provider.)

| Field | Meaning |
|---|---|
| `source`, `otherSources` | The one provider every market indicator is computed from, and the others that have observations for the market and period (not used, so the same homes are never counted twice). |
| `estimatesExcluded` | Observations of that provider marked `ESTIMATE`, left out. Only `ACTUAL` market observations are used. |
| `nonMonthlyExcluded` | `ACTUAL` observations of that provider that do not cover exactly one calendar month (weekly, quarterly or yearly figures), left out. Market evidence accepts any period, but every indicator counts months: a weekly figure read as a month would make months of supply about four times too high and the absorption rate four times too low. |
| `unit` | `COUNT`, `PERCENT`, `MONTHS`, `DAYS` or `PERSONS` |
| `period` | `NEWEST_MONTH`, `PERIOD_TOTAL`, `PERIOD_MONTHLY_AVERAGE`, `YEAR_OVER_YEAR` or `NEWEST_YEAR`; `periodStart`/`periodEnd` give the exact dates the value covers |
| `previousValue`, `previousPeriodStart`, `previousPeriodEnd` | For a `YEAR_OVER_YEAR` indicator, the value it is compared with; null otherwise |
| `observations` | Monthly (or yearly) observations behind the value: the sample size |
| `status`, `statusReason` | See the status rules below. `value` is filled only when the status is `AVAILABLE`. |

## Indicators and periods

"Newest month" is the newest calendar month of the period with an actual observation of the chosen provider that
reports the figure. A month is an observation from the first to the last day of one calendar month; any other period
is left out (`nonMonthlyExcluded`). Percentages and ratios are rounded to one decimal.

### Inventory

| Code | Definition | Unit | Period |
|---|---|---|---|
| `ACTIVE_LISTINGS` | Homes offered for sale | COUNT | NEWEST_MONTH |
| `ACTIVE_LISTINGS_AVERAGE` | Average of the monthly active listings | COUNT | PERIOD_MONTHLY_AVERAGE |
| `NEW_LISTINGS` | Homes newly put on the market, summed | COUNT | PERIOD_TOTAL |
| `MEDIAN_DAYS_ON_MARKET` | The provider's median days on market | DAYS | NEWEST_MONTH |
| `PRICE_REDUCED_SHARE` | Listings with a price reduction ÷ active listings of the same month × 100 | PERCENT | NEWEST_MONTH |
| `MONTHS_OF_SUPPLY` | Active listings of the newest month ÷ average monthly recorded sales of the period | MONTHS | NEWEST_MONTH |

### Demand

| Code | Definition | Unit | Period |
|---|---|---|---|
| `RECORDED_SALES` | Recorded (closed) sales | COUNT | NEWEST_MONTH |
| `RECORDED_SALES_TOTAL` | Recorded sales, summed | COUNT | PERIOD_TOTAL |
| `RECORDED_SALES_CHANGE` | Recorded sales of the newest month against the same month one year earlier (same provider; that month may be before the period) | PERCENT | YEAR_OVER_YEAR |
| `ABSORPTION_RATE` | Recorded sales ÷ active listings of the same month × 100 (the newest month that has both) | PERCENT | NEWEST_MONTH |
| `POPULATION_CHANGE` | County population against the year before (Census Bureau estimates, July 1), source `CENSUS_PEP` | PERCENT | YEAR_OVER_YEAR |
| `NET_MIGRATION` | People who moved into the county minus people who left (Census Bureau estimates, July 1 to June 30), source `CENSUS_PEP` | PERSONS | NEWEST_YEAR |
| `EMPLOYMENT_CHANGE` | County employment against the same month one year earlier (BLS LAUS, model-based estimates), source `BLS_LAUS` | PERCENT | YEAR_OVER_YEAR |

The three county indicators use the newest values that end on or before the end of the period (any value when the
market has no period). They are published per county only: for a `STATE` or `ZIP` market they are `NO_DATA` with
the reason `Published per county only: ask for level=COUNTY with the county's FIPS code`. On a database without the
economic indicator table (migration V51) they are `NO_DATA` with the reason `Economic indicators are not set up on
this server yet (migration V51 not applied)`, and the market indicators still answer. Their sources publish
estimates only (see `economic-indicators.md`), which the definitions say.

## Status rules

| Status | When | `value` |
|---|---|---|
| `AVAILABLE` | The evidence supports the indicator | filled |
| `INSUFFICIENT_DATA` | A period total or average has fewer than **3** months; a ratio or a change would divide by fewer than **10** listings or sales; a year-over-year change has no value one year earlier | null; `statusReason` and `observations` give the sample, e.g. `6 active listings in 2026-10, at least 10 are needed` |
| `NO_DATA` | The figures it needs were not imported for the market, period and provider, or the provider does not report them | null; `statusReason` says what is missing |

**Missing inventory is never read as demand.** A market without listing observations has inventory `NO_DATA`, not
zero active listings, and its demand indicators come only from its own recorded sales: a market with listings but
no sales has `RECORDED_SALES`, `ABSORPTION_RATE` and `MONTHS_OF_SUPPLY` `NO_DATA`. Ratios always use figures of the
same provider and month.

## Omitted demand measures

Returned in `omittedMeasures` with every answer, never estimated:

| Code | Reason |
|---|---|
| `PENDING_SALES` | No authorized source of pending or under-contract listings is imported yet: the market evidence has recorded sales and active listings only, and the listing import (SCRUM-119) is not available |
| `BUYER_ACTIVITY` | No source of buyer activity (showings, searches, listing views) is imported |
| `SALE_TO_LIST_RATIO` | The provider's median sale price and median asking price describe different homes; dividing one by the other would not measure what buyers pay against the asking price |
| `RENTAL_DEMAND` | Rent evidence (SCRUM-132) is not part of the available evidence yet |
| `FINANCING_ACTIVITY` | Financing data is outside the market evidence contract and is not imported |

When a source becomes available, the measure moves from this list to the `demand` section.

## Coverage

The indicators cover whatever has been imported. As of 2026-12-03 no market evidence provider is authorized
(`market-evidence-ingestion.md`), so in shared environments the market indicators are `NO_DATA` everywhere; the
county indicators follow the economic indicator imports.

## Code

| Layer | File |
|---|---|
| Controller | `controller/MarketInventoryDemandController` |
| Service | `service/MarketInventoryDemandService` (definitions, rules and constants `MIN_MONTHS`, `MIN_SAMPLE`, `DEFAULT_PERIOD_MONTHS` in the Javadoc), `service/impl/MarketInventoryDemandServiceImpl` |
| Response | `dto/MarketInventoryDemandDTO` |
| Queries | `MarketEvidenceObservationRepository.findMarket` (newest calendar month for the default period), `findInPeriod` (shared with SCRUM-134), `EconomicIndicatorJdbcRepository.findObservations`, `ReferenceDataScopeService.hasTable` (V51 present) |
| Security | `SecurityConfig`: `GET /api/market-statistics/**` authenticated |

## Manual verification

Collection `docs/postman/SCRUM-135-market-inventory-demand.postman_collection.json` (set `password`). Its expected
values come from the `TEST_135` rows of `docs/postman/samples/market-inventory-demand/test_data.sql`: load them into
a **local test database only** (the file deletes and re-inserts its own rows). Never load them into a shared
environment.

| # | Case | Expected |
|---|---|---|
| 02 | County 12099, default period | `200`; period 2025-11-01 to 2026-10-31; provider `TEST_135_A`, `TEST_135_B` in `otherSources`, 1 estimate excluded; 13 indicators all `AVAILABLE` with definition, unit and period; months of supply 3.5, absorption 30.6, sales change 19.7 (1,460 against 1,220), population and employment change 2.0; 5 omitted measures |
| 03 | Same county, `from=2026-08-01&to=2026-10-31` | `defaultPeriod` false; recorded sales total 4,320 over 3 months |
| 04 | `source=test_135_b` (sales only) | Inventory `NO_DATA`, recorded sales 920, absorption `NO_DATA` |
| 05 | ZIP 33401 (2 months, 6 listings) | Single-month counts given; totals and averages `INSUFFICIENT_DATA` (2 months); ratios `INSUFFICIENT_DATA` (6 listings); county indicators `NO_DATA` per county only |
| 06 | ZIP 33480 (listings, no sales) | Listings given; sales, absorption and months of supply `NO_DATA` |
| 07 | ZIP 33405 (sales, no listings) | Inventory `NO_DATA`, never 0; recorded sales 25 |
| 08 | ZIP 33499 (nothing imported) | `200`, no period, every indicator `NO_DATA` |
| 09 | County 12011 (one population year) | Population change `INSUFFICIENT_DATA`; migration and employment `NO_DATA` |
| 10 | State `fl` (an `ESTIMATE` row only) | Code `FL`; market indicators `NO_DATA` |
| 11–17 | `level=TOWN`, ZIP `3340`, county `Palm`, no code, only `from`, `to` before `from`, date `2026-13-01` | `400` with the message |
| 18–19 | No token, invalid token | `401` |

### 2026-12-03, local run

Local Docker database with V48 and V51 and the test rows, application from this branch with the local Keycloak:
19 of 19 requests, 60 of 60 checks passing. The values of request 02 were also recomputed by hand from the test rows.
The existing market evidence, economic indicator and security tests still pass.

## Tests

`MarketInventoryDemandServiceImplTest` (repositories mocked):

| Case | Checks |
|---|---|
| invalid input | no level, only one of `from`/`to`, `to` before `from`: `400`, nothing read |
| monthly data of one provider | every market indicator and its period, sample size and value, by hand from the rows |
| weekly rows next to monthly ones | weekly rows left out and counted in `nonMonthlyExcluded`; the figures are those of the months |
| weekly rows only | every market indicator `NO_DATA`, the reason says observations of other periods are not used |
| default period | placed on the newest calendar month (a newer weekly row is ignored), on the given provider's newest month with `source` |
| provider choice | the provider with the most months; the others in `otherSources`, its estimates counted |
| recorded sales with more and newer months | neither the default period nor the provider; listed in `otherSources`; used with `source=COUNTY_APPRAISER_SALES` |
| fewer than 3 months or 10 listings | `INSUFFICIENT_DATA` with the reason, value null |
| no listings, or no sales | the missing side `NO_DATA`, never 0 |
| year-over-year sales | compared with the same calendar month a year earlier only, not a weekly row starting that day |
| county context | `NO_DATA` per county only for a ZIP; values and year-over-year changes for a county; `NO_DATA` without V51, not queried |
