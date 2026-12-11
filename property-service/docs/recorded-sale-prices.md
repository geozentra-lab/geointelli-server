# Monthly sale prices from our recorded sales (SCRUM-220, SCRUM-221)

The county property appraisers' sales we already hold (`sales`, about 39 million rows) are turned into monthly
market figures: for every ZIP code and every county, per calendar month, how many qualified residential sales were
recorded and at what median price, average price and median price per square foot. The rows go to
`market_evidence_observations` (see [market-evidence-ingestion.md](market-evidence-ingestion.md)) and are read with
`GET /api/market-evidence?level=ZIP&code=33139&type=SALE&source=COUNTY_APPRAISER_SALES`. Since SCRUM-221 the same
job also writes the figures of every 3 consecutive months (source `COUNTY_APPRAISER_SALES_3M`, below), which the ZIP
heatmap shows ([map-heatmap.md](map-heatmap.md)).

They are a separate series, not a provider: the inventory and demand indicators
([market-inventory-demand.md](market-inventory-demand.md)) and the area summary use them only when asked for with
`source=COUNTY_APPRAISER_SALES`. Without `source` those panels choose the provider with the most months and place
their default period on its newest month; our sales, with more months than any provider, sales only and the current,
still incomplete month, would win both and hide the provider's listings. The 3-month rows are not a provider either
and those panels never use them. The heatmap reads the 3-month rows for its sale values, never the 1-month ones.

## What is written

| Column | Value |
|---|---|
| `source` | `COUNTY_APPRAISER_SALES` |
| `evidence_type`, `observation_kind`, `currency` | `SALE`, `ACTUAL`, `USD` |
| `geography_level`, `geography_code` | `ZIP` (first 5 digits of the parcel's address ZIP) or `COUNTY` (5-digit FIPS) |
| `geography_name` | the county's name on COUNTY rows (`counties.name`, as stored); empty on ZIP rows |
| `county_id`, `state_id` | the county of a COUNTY row; for a ZIP row, the county with the most of its sales that month (lowest FIPS on a tie); the state is that county's |
| `period_start`, `period_end` | first and last day of the calendar month |
| `sale_count` | qualified sales of the month |
| `median_sale_price`, `average_sale_price` | of those sales; the median as PostgreSQL's `percentile_cont(0.5)` (mean of the two middle prices of an even count), both rounded to cents |
| `median_sale_price_per_sqft` | median of price / heated area over the sales whose heated area is 200–20,000 sq ft; empty when none |
| `source_dataset` | `sales table, sale-qualification-codes.csv <first 12 hex digits of the file's SHA-256>`: which mapping made the row |
| `source_release_date` | the run date (the day the sales were read) |
| `import_job_id`, `imported_at` | the ingestion job and the time of the write |

A row exists only for a month with at least one qualified sale. **No STATE rows**: our sales cover the 67 Florida
counties and Maricopa (AZ) only, unevenly (two Florida counties have no usable qualification code, below), so a state
figure would be a figure of whichever counties happen to be covered; a reader that needs one sums the county rows it
trusts. Months are always calendar months, the unit the liquidity indicators count in.

## 3-month windows (SCRUM-221)

For every ZIP and county and every month M of the run, one more row covers M and the 2 months before it, with the
same columns as above except:

| Column | Value |
|---|---|
| `source` | `COUNTY_APPRAISER_SALES_3M` |
| `period_start`, `period_end` | first day of M - 2 months, last day of M (e.g. 2026-05-01 to 2026-07-31 for M = July 2026) |
| `sale_count`, prices | over all the qualified sales of the 3 months together |
| `county_id` of a ZIP row | the county with the most of its sales over the 3 months |

The medians are computed from the 3 months' prices together, **never combined from the monthly medians**: the median
of three medians is not the median of the sales (sales of 100,000 in January, 200,000 and 900,000 in February and
300,000 in March give a window median of 250,000; the monthly medians 100,000, 550,000 and 300,000 would give 300,000). A row exists when the window has at
least one qualified sale. Same rules, same mapping, same exclusions: a window is exactly the sales of its 1-month rows.

**No migration**: the rows go to the same table under their own source; the unique key includes `period_start` and
`period_end`, so a 3-month row never collides with a 1-month one.

Readers: `GET /api/market-evidence?level=ZIP&code=33139&type=SALE&source=COUNTY_APPRAISER_SALES_3M`, and the
heatmap's `salePrice`, `salePricePerSqft`, `homesSold` and `salePriceChange12m`.

## Running it

It is an ingestion job (`ImportJobType.RECORDED_SALE_STATISTICS`, dataset `RECORDED_SALE_PRICES`), with no input
file and no migration: `ingestion_jobs.job_type` and `dataset` have no check constraint.

* **Backfill and manual runs (admin):** `POST /api/admin/market-evidence/recorded-sales/refresh?from=yyyy-MM&to=yyyy-MM`.
  `from` defaults to `market-evidence.recorded-sales.backfill-from` (`2015-01`), `to` to the current month; `to`
  may not be after the current month, `from` not before 1900-01. Answers 202 with the job and its `Location`; 409
  when a job of this kind is already queued or running, or V48 is missing. Under `/api/admin/**`, so the admin realm
  role is required (401 without a token, 403 without the role).
* **Daily refresh:** `RecordedSalePriceScheduler` queues the current month and the 5 before it
  (`refresh.months: 6`), 15 minutes after startup and then every 24 hours, as user `scheduler`; a job already running
  is not an error. On by default, `RECORDED_SALES_REFRESH_ENABLED=false` turns it off; off in `application-test.yml`.
* **Following a job:** `GET /api/ingestion/jobs/{id}` or `GET /api/admin/import-jobs/{id}`. Counters are sales:
  `total` read, `completed` qualified, `skipped` excluded. When the job ends, its `currentStep` gives the rows written
  (`Done 2015-01..2026-12: N ZIP, M county, W 3-month rows, Q of T sales qualified`) and its items (status `SKIPPED`) list
  every exclusion count (`EXCLUDED <RULE>`), every unmapped code with its county and number of sales
  (`UNMAPPED <fips> <code>`), the qualified sales without a ZIP (county rows only) and those without a usable heated
  area (no price per sq ft). A failed run is retried with `POST /api/admin/import-jobs/{id}/retry` (same months).

Configuration (`application.yml`, `market-evidence.recorded-sales`): `backfill-from`, `price-floor` (10000),
`refresh.enabled`, `refresh.months`, `refresh.initial-delay-millis`, `refresh.delay-millis`.

### Re-runs replace

The months are done in chunks of at most 12. For each chunk the sales are read in a read-only transaction, then
**one transaction** deletes every `COUNTY_APPRAISER_SALES` SALE row whose `period_start` is in the chunk and inserts
the new rows, together with the job's progress. A reader sees a month either as before or as recomputed, never half
written; a month that has no qualified sale any more loses its old row; months outside the run and other sources are
never touched. The daily 6-month run is a single chunk, so a single transaction. An interrupted job resumes after its
last committed chunk; the checkpoint keeps the exclusion counts (and since SCRUM-221 the 3-month row count) so the
final report covers the whole run.

**3-month rows (SCRUM-221).** Each chunk also reads the **2 months before it** (never before 1900-01), so the windows
ending in its first two months are complete. Those look-back sales only fill the windows: they are not counted in the
job's counters or exclusions and give no 1-month row (their own chunk or run does that), so no sale is counted twice.
In the same transaction as the 1-month rows, every `COUNTY_APPRAISER_SALES_3M` SALE row whose **`period_end`** falls
in the chunk is deleted and the chunk's windows are inserted. The daily run thus rewrites the windows ending in the
last 6 months, which reach back 8 months.

## Which sales count

### 1. Qualification codes: `src/main/resources/market/sale-qualification-codes.csv`

A reviewed file, one rule per line: `county_fips, code, description_prefix, decision, reason`.

* A **code rule** (empty `description_prefix`) gives the decision of a `sales.qualified_flag` value, trimmed, in one
  county; county `*` is a Florida DOR code used by every Florida county (FIPS 12xxx) unless the county has its own
  rule for the same code.
* A **description rule** makes the sales of a code stricter when the lower-cased `qualification_description` starts
  with its text (code `*` = any code). Needed because several counties store DOR 03/05 situations under `Q` with the
  DOR wording ("Arm's length transaction transferring multiple parcels…") or their own (Miami-Dade "Qual on DOS,
  multi-parcel sale", Alachua "qualified, multi trans"). A description rule can only exclude.
* Decisions: `QUALIFIED` (counted), `EXCLUDED`, `MULTI_PARCEL` (the price covers several parcels). A blank code, or a
  code without a rule, is excluded and counted (unmapped codes per county and code). The file is validated at
  startup; a bad line stops the application rather than a run.

Contents: 208 code rules (37 QUALIFIED, 161 EXCLUDED, 10 MULTI_PARCEL) and 12 description rules. They cover all 994
(county, code) pairs of the sales recorded since 2023 (`src/test/resources/market/sale-codes-seen.csv`, checked by
`SaleQualificationMappingTest`); 51 counties also have blank codes. The 2025 run on RDS found no unmapped code;
2015–2022 were not checked, and any code of those years without a rule is listed by the job.

| Codes | Decision |
|---|---|
| Florida DOR `01`, `02` (arm's length by deed examination / documented evidence) | QUALIFIED |
| DOR `03` (property changed physically since the sale), `04` (legal description changed) | EXCLUDED: the parcel record no longer describes what sold, so price per sq ft would be wrong |
| DOR `05` | MULTI_PARCEL |
| DOR `11`–`44` (quit claim, financial institution, life estate, partial interest, government, bankruptcy, affiliated parties, not exposed to market, forced sale, bulk…), `98`, `99`, rare `06`, `07`, `10` | EXCLUDED |
| County letters `Q`, Collier `Y`, St. Lucie `0001`/`0002`, Baker and Glades `1`/`2` | QUALIFIED |
| `U`, Collier `N`, Citrus `O`/`L`/`G`/…, St. Lucie `01xx`/`03xx`, Hernando `X`/`D`/`S` (median $100) | EXCLUDED |
| Citrus/Hernando/Pinellas `M`, St. Lucie `0205`, Baker/Glades `5` | MULTI_PARCEL |
| Maricopa `X` (no reject, warning or exempt code; median $470,000), `W1` (out-of-state buyer or seller; median $510,000) and `W4` (name or address added from the deed) | QUALIFIED: warnings, not rejects |
| Maricopa other `W` warnings (related parties, missing signature or notary, seller carryback, use code mismatch, non-profit), all `R` rejects, `A`/`B` codes | EXCLUDED; `W15`, `W16`, `R19` MULTI_PARCEL |

**Uncertain, excluded to be safe** (reason starts with `UNCERTAIN`): Citrus `X` "BY LTR RES" (median $115,000 since
2015, same as its `Q`), Citrus `W` "BY LTR DEF", Citrus `A`, Citrus `Z` "BY APPRA-Q" (median $7,500), Santa Rosa `C`
(no description, median $387,000, none under $1,000, about 7% of its sales), Putnam `00 I` (median $160,000, 0.6%
under $1,000: looks like qualified-improved) and `00 V`. Confirming any of these with the county moves its sales in
by changing one line.

### 2. Cleaning rules, in order

Each sale is counted under the first rule that excludes it (`RecordedSaleExclusion`), so the counts add up to the
sales read minus the qualified ones.

| Rule | Excludes |
|---|---|
| `DUPLICATE_RECORD` | a second row of the same parcel, date and price (the first is kept) |
| `INVALID_DATE` | dates before 1900-01-01 or after the run date; counted once per run, with its first chunk, over the whole table |
| `COUNTY_NOT_COVERED` | parcels without a county, or outside Florida and Maricopa |
| `BLANK_CODE`, `UNMAPPED_CODE`, `EXCLUDED_CODE`, `MULTI_PARCEL_CODE` | the qualification code (section 1) |
| `MULTI_PARCEL_DEED` | one deed recorded on several of our parcels: same county, date and price, and the same instrument number or the same book and page (blank and `0` mean none), on more than one parcel. Every parcel of the deed is excluded. Same rule as the comparable sales (ComparableCandidateRepository), with the price added |
| `PRICE_BELOW_FLOOR` | no price, or under $10,000 (`price-floor`): nominal transfers |
| `NOT_RESIDENTIAL` | parcels whose use code is not residential, or have none |

**Residential use codes** (`properties.dor_code`). Florida: DOR land use **01** single family (townhouses
included), **02** mobile home, **04** condominium, **05** cooperative, **08** multi-family under 10 units. Left out:
00 vacant, 03 multi-family of 10+ units, 06 retirement homes, 07 miscellaneous residential, 09 common elements and
every non-residential code. Counties store the DOR code in several layouts, all read by
`RecordedSaleRules.floridaUseCode`: `01`; Collier and Lee `1`; `0101` and Lee `100`/`1000` (DOR code then 2 digits);
Alachua and Putnam `00100`; Franklin and Santa Rosa `000100`; DeSoto, Lake, Pasco, Sarasota `001`; Broward `01-01`.
Maricopa (Arizona use codes): 01xx single family except 0197 (associated parcel), 07xx condominium and townhouse
except 0716 (common area), 0320–0349 duplex to fourplex; manufactured homes (08xx) are left out because the codes mix
land-only parcels with homes.

A qualified sale whose address has no 5-digit ZIP counts in its county row only; one without a heated area of
200–20,000 sq ft counts in the prices but not in the price per sq ft.

## Performance (RDS, read-only, December 2026)

There is **no index on `sales(sale_date)`**. The planner reads the dates from `idx_comparable_sales_instrument_date`
(`btrim(instrument_number), sale_date`) as a full index scan, then joins `properties` on its primary key and
`addresses` on `property_id` (unique).

| Read | Rows | Time |
|---|---|---|
| One month (2025-11), deed windows, counted in the database (psql) | 82,565 | 48 s |
| One year (2025), same | 1,316,471 | 78 s |
| Job read of 2025-10 from a workstation (rows streamed to Java, with the invalid-date scan) | 100,584 | 104 s |
| Job read of 2025 from a workstation | 1,318,503 | 161 s |

So a daily 6-month run costs one scan of about a minute or two, and the 2015–2026 backfill 12 such scans (about 15–30
minutes). Since SCRUM-221 each chunk reads 2 more months (a daily run reads 8 months, a 12-month chunk 14); the cost
is the same index scan, and the windows are built in memory from the prices already read. An index would make the monthly reads proportional to the months read; it is **not** added here:

```sql
CREATE INDEX CONCURRENTLY idx_sales_sale_date ON sales (sale_date);
```

## Results on RDS for 2025 (read-only run of the job's read and rules)

1,318,503 sales read (all of 2025, plus the 1,956 rows dated before 1900 or after 2026-12-06), 397,748 qualified
(30%), 11,573 rows (10,906 ZIP, 667 county). No unmapped code.

| Exclusion | Sales |
|---|---|
| `DUPLICATE_RECORD` | 26,617 |
| `INVALID_DATE` | 1,956 |
| `BLANK_CODE` | 172,298 |
| `EXCLUDED_CODE` | 573,580 |
| `MULTI_PARCEL_CODE` | 59,592 |
| `MULTI_PARCEL_DEED` | 8,629 |
| `PRICE_BELOW_FLOOR` | 6,161 |
| `NOT_RESIDENTIAL` | 71,922 |
| `UNMAPPED_CODE` | 0 |

Qualified sales without a ZIP: 878; without a usable heated area: 12,978.

## Verification: Miami-Dade, October 2025

The job's result was compared with a hand-written read-only query (below), which applies the same rules directly
for Miami-Dade (codes `Q`, `01`, `02` minus the two Miami-Dade description rules, one row per parcel, date and price,
no other parcel with the same date, price and instrument or book/page, price ≥ $10,000, DOR 01/02/04/05/08):

| | Job | Manual SQL |
|---|---|---|
| ZIP 33139, sales | 3 | 3 |
| ZIP 33139, median | $3,900,000 | $3,900,000 |
| County 12086, sales | 1,300 | 1,300 |
| County 12086, median | $613,000 | $613,000 |

ZIP 33139 (Miami Beach) is thin in our data: only 13 sale rows in that month, few of them condominium units; the
county check is the stronger one.

```sql
WITH md AS (
    SELECT s.id, s.property_id, s.sale_date, s.sale_price, BTRIM(s.qualified_flag) AS flag,
           LOWER(BTRIM(s.qualification_description)) AS descr, p.dor_code, LEFT(BTRIM(a.zip), 5) AS zip5,
           BTRIM(s.instrument_number) AS inst, BTRIM(s.official_record_book) AS book,
           BTRIM(s.official_record_page) AS page
    FROM sales s
    JOIN properties p ON p.id = s.property_id
    JOIN counties c ON c.id = p.county_id AND c.fips_code = '12086'
    LEFT JOIN addresses a ON a.property_id = p.id
    WHERE s.sale_date >= DATE '2025-10-01' AND s.sale_date < DATE '2025-11-01'
), firsts AS (
    SELECT DISTINCT ON (property_id, sale_date, sale_price) * FROM md ORDER BY property_id, sale_date, sale_price, id
), qualified AS (
    SELECT f.* FROM firsts f
    WHERE f.flag IN ('Q', '01', '02')
      AND f.descr NOT LIKE 'qual on dos, multi-parcel%' AND f.descr NOT LIKE 'qual on dos, but significant phy change%'
      AND f.sale_price >= 10000
      AND LEFT(BTRIM(f.dor_code), 2) IN ('01', '02', '04', '05', '08')
      AND NOT EXISTS (SELECT 1 FROM md o WHERE o.property_id <> f.property_id AND o.sale_date = f.sale_date
                      AND o.sale_price = f.sale_price AND f.inst NOT IN ('', '0') AND o.inst = f.inst)
      AND NOT EXISTS (SELECT 1 FROM md o WHERE o.property_id <> f.property_id AND o.sale_date = f.sale_date
                      AND o.sale_price = f.sale_price AND f.book NOT IN ('', '0') AND f.page NOT IN ('', '0')
                      AND o.book = f.book AND o.page = f.page)
)
SELECT 'ZIP 33139' AS geography, count(*) AS sales, percentile_cont(0.5) WITHIN GROUP (ORDER BY sale_price) AS median
FROM qualified WHERE zip5 = '33139'
UNION ALL
SELECT 'COUNTY 12086', count(*), percentile_cont(0.5) WITHIN GROUP (ORDER BY sale_price) FROM qualified;
```

## Known gaps

* **Counties without rows:** Highlands stores no qualification code at all (54,362 blank since 2023) and Putnam's
  codes are undocumented (see the uncertain list), so neither gets a row. Palm Beach, Polk, Orange, Pasco, Collier,
  Monroe and Washington also have many blank codes; their rows rest on the coded sales only.
* **Pasco** stores villas and townhomes as DOR 07 ("single family villa/townhome"), which is left out statewide.
* **Miami-Dade condominiums** look under-covered in our `sales` (about 260 qualified condo sales a month for the
  whole county), so condo-heavy ZIP codes such as 33139 have few sales.
* County names on COUNTY rows are `counties.name` as stored (for example `PalmBeach` on RDS).

## Code

* `RecordedSalePriceController` — admin trigger; `IngestionLaunchServiceImpl.startRecordedSalePrices` — validation
  and queueing; `RecordedSalePriceScheduler` — daily refresh.
* `RecordedSalePriceJobWorker` — chunks, transactions, checkpoint and job items.
* `JdbcRecordedSaleRepository` — the read (deed windows) and the replace.
* `SaleQualificationMapping` — the reviewed file; `RecordedSaleRules` — the cleaning rules;
  `RecordedSaleStatistics` — counts, monthly medians and the 3-month windows (SCRUM-221).
* Tests: `SaleQualificationMappingTest`, `RecordedSaleRulesTest`, `RecordedSaleStatisticsTest`, `RecordedSalePriceJobWorkerTest`,
  `RecordedSalePriceSecurityTest`, `RecordedSalePriceSchedulerTest`, `IngestionLaunchServiceImplTest`, and the
  opt-in `RecordedSalePriceDatabaseTest` (`ENVIRONMENTAL_TEST_DB_URL` pointing at a local `_test` database).
