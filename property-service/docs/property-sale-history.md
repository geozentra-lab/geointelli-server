# Property sale history — qualified sales only

Ticket SCRUM-228. The sale history of a property (`PropertyDTO.sales`) lists only **qualified** sales: real,
arm's-length market sales. Transfers between relatives, $0 or $100 deeds, foreclosures, corrective deeds and
multi-parcel sales are recorded by the counties too, but they say nothing about what the property sold for, so they
are not returned.

No migration. No new endpoint. No change to the stored sales: every recorded sale stays in the `sales` table.

## Where it applies

| Endpoint | Field |
|---|---|
| `GET /api/properties/id/{id}` | `sales` |
| `GET /api/properties/{folio}?countyId=` (and `subdivisionId=`) | `sales` |
| `GET /api/properties/external/{folio}` (Miami-Dade API) | `sales` |
| Property comparison (`docs/property-compare-endpoint.md`) | `lastSale` = the newest qualified sale |

All of them build `PropertyDTO` with `PropertyMapper.toDTO`, which fills `sales` through
`QualifiedSaleHistoryMapper`. `PropertyMapper.toEntity` (imports) is **not** filtered.

## The rule

One shared component: `QualifiedSaleRule` (`service/impl`). A sale is qualified when **all** of these hold:

| # | Check | Otherwise |
|---|---|---|
| 1 | It has a sale date | left out |
| 2 | Its price is at least **$10,000** (`RecordedSaleRules.DEFAULT_PRICE_FLOOR`, the SCRUM-220 floor) | left out ($0 and $100 deeds) |
| 3 | The property's county has a FIPS code (`counties.fips_code`, V42) | left out |
| 4 | Its qualification code (`sales.qualified_flag`) is not blank | left out |
| 5 | `SaleQualificationMapping` decides **QUALIFIED** for that code in that county | left out (EXCLUDED, MULTI_PARCEL, or no rule) |

Step 5 reuses the reviewed file `src/main/resources/market/sale-qualification-codes.csv` of SCRUM-220 (see
`docs/recorded-sale-prices.md`): the county's own code rule first, else the Florida-wide DOR rule (`*`) for a Florida
county; then the description rules, which can only make a sale stricter (for example Miami-Dade `Q` with
"qual on dos, multi-parcel"). The file is read once, at startup.

Qualified sales are sorted **newest first** (same date: highest id first).

### Examples (Seminole, FIPS 12117, Florida-wide rules)

| Sale | Price | Code | Returned? |
|---|---|---|---|
| 2024-03-10 | $420,000 | 01 (qualified on the deed) | yes |
| 2021-06-02 | $100 | 11 (corrective deed) | no: price and code |
| 2019-01-15 | $350,000 | 30 (between relatives) | no |
| 2015-05-01 | $2,000,000 | 05 (several parcels) | no |
| 2012-08-20 | $150,000 | 12 (financial institution) | no |
| 2008-02-11 | $280,000 | ZZ (no rule) | no |
| 2003-09-30 | $190,000 | 02 (qualified on evidence) | yes |

Response: `sales` = the 2024 sale, then the 2003 sale.

## Counties without qualification data

A county whose codes are not in the file — today every county outside Florida except Maricopa (04013), for example
the Connecticut towns of SCRUM-226 — or a county without a FIPS code returns an **empty** `sales` list. A sale with a
blank or unknown code is left out in every county. We do not show unchecked transfers as real sales; to show a new
county's sales, add its codes to the reviewed file (one PR).

## Non-qualified sales

Dropped from the response; there is no option to include them (product decision for SCRUM-228). They stay in the
database. An option such as `includeAllSales=true` can be added later without changing the rule.

## Other rules of a "qualified sale"

| User | Rule | Changed? |
|---|---|---|
| Monthly sale prices (SCRUM-220) | `RecordedSaleRules.exclusion`: the same mapping and floor, plus duplicate records, multi-parcel deeds found across parcels, and residential land use only | no |
| Comparables (`ComparableCandidateRepository`) | SQL: price > 0, flag `Q`, three allowed descriptions, no deed shared with another parcel | no |
| Valuation `lastSale` | Read from the stored model output (Python pipeline) | no |

Why the history does not use the whole SCRUM-220 rule: finding a multi-parcel deed across parcels needs the sales of
other properties (one more query per property), and the land use check is for market statistics, not for one
property's own history. Multi-parcel deeds are left out here through their code (DOR 05) and the description rules.

Why the comparables keep their rule: it is a stricter SQL filter, written for Miami-Dade codes, that runs inside the
candidate search; moving it to the mapping would change which comparables are returned, which needs its own review.
SCRUM-228 leaves its results unchanged.

## Queries

The sales are filtered in memory, from the collection already loaded with the property; the county's FIPS code is
read from the same `counties` row as its name. The mapping file is loaded once. The rule adds no query, so loading
properties takes the same number of queries as before (`PropertySaleHistoryEndpointTest` checks a single repository
call per request).

## Tests

| Test | What it checks |
|---|---|
| `QualifiedSaleRuleTest` | codes per county, Florida-wide fallback, Maricopa, unknown codes and counties, blank code, price floor, missing date, description rules, order |
| `PropertyMapperSaleHistoryTest` | `toDTO` returns only qualified sales newest first, empty history for unknown counties, `toEntity` keeps every sale |
| `PropertySaleHistoryEndpointTest` | `GET /api/properties/id/{id}` and `GET /api/properties/{folio}` through the real service and mappers |
