# ZIP heatmap of a county (SCRUM-215, SCRUM-221)

`GET /api/map/heatmap?county=12086` returns every ZIP area of a county (Census ZCTA, migration V62) with its
outline, a label point and the values of the map's heatmap views, so the frontend switches views without a new
request. Guests and signed-in callers can read it (SCRUM-212, [guest-access.md](guest-access.md)).

| Parameter | Required | Meaning |
|---|---|---|
| `county` | yes | Five-digit county FIPS code, e.g. `12086` (Miami-Dade). Missing, not five digits or unknown: 400. |
| `source` | no | Listing provider, any case. Without it, the provider covering the most ZIPs of the county (then the first by code). |
| `saleSource` | no | SCRUM-221: sale source, any case, e.g. `COUNTY_APPRAISER_SALES_3M`. Without it, the sale source covering the most ZIPs (then the first by code). |

## Values of each ZIP

| Code | Name | Unit | Read from |
|---|---|---|---|
| `price` | Median listing price | `USD` | the ZIP's newest ACTUAL calendar month of listing (ASKING) evidence |
| `pricePerSqft` | Median price per sqft | `USD_PER_SQFT` | same month |
| `activeListings` | Homes for sale | `COUNT` | same month |
| `priceChange12m` | 12 month price change | `PERCENT` | same month against the same month one year earlier |
| `rent` | Median rent | `USD_PER_MONTH` | the ZIP's newest ACTUAL monthly rent of all sizes over one calendar month |
| `grossYield` | Estimated gross rental yield | `PERCENT` | rent x 12 / price x 100, months at most 12 apart |
| `salePrice` | Median sale price | `USD` | SCRUM-221: the county's 3-month sale window (below) |
| `salePricePerSqft` | Sale price per sqft | `USD_PER_SQFT` | same window |
| `homesSold` | Homes sold | `COUNT` | qualified sales of the same window |
| `salePriceChange12m` | 12 month sale price change | `PERCENT` | the window against the same 3 months one year earlier |

Each value has `unit`, `status`, `source`, `periodStart`, `periodEnd` and, when it applies, `sampleSize`,
`previousValue`, `previousPeriodStart`, `previousPeriodEnd` (changes), `rentType`, `rentSource`, `rentPeriodStart`,
`rentPeriodEnd` (rent, yield). Null fields are left out of the JSON.

| Status | Meaning |
|---|---|
| `AVAILABLE` | `value` is filled |
| `INSUFFICIENT_DATA` | some evidence, below the minimum: `value` is null, `statusReason` says why |
| `NO_DATA` | no evidence for this ZIP: `value` is null, `statusReason` says why. **Never 0.** |

`legend` gives, per code, the smallest and largest `AVAILABLE` value and how many ZIPs have one. `sources` names
the listing provider, the rent provider and type, the sale source and window, and the other sources with data for the
county's ZIPs (listed, not used).

## Listing and rent values (SCRUM-215)

* One listing provider and one rent provider and type for the whole answer, so the ZIPs compare.
* Price, price per sqft and price change: `INSUFFICIENT_DATA` when the provider reports fewer than 10 active
  listings for the month (either month of a change); without a count the provider's figure is kept (SCRUM-135).
* Rent: `INSUFFICIENT_DATA` behind fewer than 10 reported listings, leases or survey units.
* Gross yield: `INSUFFICIENT_DATA` when its rent or price is, or when their months are more than 12 apart.

## Sale values (SCRUM-221)

The sale values come from our recorded sales, summed over **3 calendar months**: one month of one ZIP is often too
thin (a few sales), three months give a usable median. The rows are written by the recorded sale prices job as
source `COUNTY_APPRAISER_SALES_3M` (see [recorded-sale-prices.md](recorded-sale-prices.md#3-month-windows-scrum-221)).
The heatmap never reads the 1-month rows (`COUNTY_APPRAISER_SALES`) as ZIP values.

### One source for the whole map

The sale source is `saleSource` when given, otherwise the source of ACTUAL `SALE` rows over exactly 3 calendar months
(`period_start` on day 1, `period_end` = start + 3 months - 1 day) covering the most ZIPs of the county. Sources are
**never mixed**: a ZIP the chosen source lacks is `NO_DATA` (`No sale recorded by <source> for ZIP <zip> in
<window>`), never filled from another source. The other sources are listed in `sources.otherSaleSources`.

### One window for the whole county

All ZIPs share one window, given in `sources.saleWindowStart` and `sources.saleWindowEnd` ("sale data through"). Its
last month is the **newest month with a 3-month row of the source that**:

1. is **before the current month** (America/New_York time): the current month is never complete;
2. is **complete** for the county: the county's sales that month are **at least half the median of its monthly sales
   over the 12 months before**. Recording deeds takes weeks, so a month just ended can hold only part of its sales;
   a window ending there would show too few homes sold and a biased price.

The county's monthly sales are the 1-month `COUNTY` rows of the same sales (for `COUNTY_APPRAISER_SALES_3M`, those of
`COUNTY_APPRAISER_SALES`; another source is checked with its own rows). Months without a county row are left out of
the median; with no earlier month to compare with, the month counts as complete. When no month qualifies, every sale
value is `NO_DATA` (`No 3-month sale window from <source> ends on a complete month before <current month> ...`) and
the window fields are null.

Example (Miami-Dade, asked on 10 September 2026): August 2026 has 1 county sale against about 70 a month before
(half the median: 35), so it is skipped; July 2026 qualifies. The window is **2026-05-01 to 2026-07-31** for every ZIP,
and the change compares it with 2025-05-01 to 2025-07-31.

### Statuses

| Value | `AVAILABLE` | `INSUFFICIENT_DATA` | `NO_DATA` |
|---|---|---|---|
| `salePrice`, `salePricePerSqft` | at least 10 sales in the window | fewer than 10 sales (`9 sales in 2026-05..2026-07, at least 10 are needed`) | no row for the ZIP, or the source gave no figure (a window without a usable heated area has no price per sqft) |
| `homesSold` | the row's count, whatever its size | — | no row for the ZIP |
| `salePriceChange12m` | both windows have at least 10 sales; `(new - old) x 100 / old`, one decimal, half up | fewer than 10 sales in either window, or no row one year earlier | no row for the ZIP |

`sampleSize` is the window's sale count; `periodStart`/`periodEnd` are the window's. Only `AVAILABLE` values enter the
legend.

## Response example (one ZIP, cut; illustrative values)

```json
{
  "county": { "fips": "12086", "name": "Miami-Dade", "state": "FL" },
  "sources": {
    "market": "REALTOR_COM_RESEARCH", "marketZips": 80, "otherMarketSources": [],
    "rent": "ZILLOW_ZORI", "rentType": "ASKING", "rentZips": 75, "otherRentSources": [],
    "sale": "COUNTY_APPRAISER_SALES_3M", "saleZips": 82, "otherSaleSources": [],
    "saleWindowStart": "2026-05-01", "saleWindowEnd": "2026-07-31"
  },
  "count": 84,
  "features": [{
    "zcta": "33157",
    "metrics": {
      "salePrice": { "value": 610000.00, "unit": "USD", "status": "AVAILABLE",
                     "source": "COUNTY_APPRAISER_SALES_3M", "periodStart": "2026-05-01",
                     "periodEnd": "2026-07-31", "sampleSize": 142 },
      "salePriceChange12m": { "value": 3.4, "unit": "PERCENT", "status": "AVAILABLE",
                              "source": "COUNTY_APPRAISER_SALES_3M", "periodStart": "2026-05-01",
                              "periodEnd": "2026-07-31", "sampleSize": 142, "previousValue": 590000.00,
                              "previousPeriodStart": "2025-05-01", "previousPeriodEnd": "2025-07-31" }
    }
  }],
  "legend": { "salePrice": { "unit": "USD", "min": 285000.00, "max": 3900000.00, "available": 71 } }
}
```

When the county has no listing, rent nor sale evidence, `message` says so, naming what was asked
(`... (sales asked from NOTHING_3M)`).

## Code

* `MapHeatmapController` — the endpoint; `MapHeatmapService` — the rules; `MapHeatmapServiceImpl` — the choice of
  sources and window, the values and the legend.
* `HeatmapReader` / `JdbcHeatmapReader` — the SQL (`saleSources`, `saleWindowEnds`, `countySaleMonths`,
  `saleWindows` for SCRUM-221; every value is a bind parameter).
* Tests: `MapHeatmapServiceImplTest`, `MapHeatmapControllerTest`, `MapHeatmapSecurityTest`, and the opt-in
  `MapHeatmapDatabaseTest` (`ENVIRONMENTAL_TEST_DB_URL` pointing at a local `_test` database).
* Postman: [postman/SCRUM-221-zip-heatmap-sale-prices.postman_collection.json](postman/SCRUM-221-zip-heatmap-sale-prices.postman_collection.json).
