# CRM deals: sale price, commission and side (SCRUM-243)

QA fix from the Dec 19 2026 pass (parent SCRUM-229). A realtor's deal (`/api/transactions`, SCRUM-79) had no money
on it. It now carries the sale price, the realtor's commission and the side the realtor represents, and the pipeline
summary returns the value of the open deals.

## Who fills the price

The realtor types it, on create or later with PATCH. Nothing is copied automatically: the asking price of a listing
(SCRUM-119 to 121) is what the seller asks, not the negotiated price of the deal, and many deals have no listing
(buyer side, county without imported listings). The frontend may prefill the field with the listing's asking price
and let the realtor correct it.

## Fields

All optional, `null` when not entered. Existing deals have `null` everywhere.

| Field | Type | Rule (otherwise 400) |
|---|---|---|
| `salePrice` | number, dollars | greater than 0, at most 1,000,000,000, at most 2 decimals |
| `commissionPercent` | number | 0 to 100, at most 2 decimals (2.5 means 2.5 %) |
| `commissionAmount` | number, dollars | 0 to 1,000,000,000, at most 2 decimals |
| `side` | `BUYER`, `SELLER` or `BOTH` | any other text is 400 |

The commission is either a percent or an amount, never both: sending both is 400. Amounts come back with two
decimals (`450000` is returned as `450000.00`).

### Create

```
POST /api/transactions
{ "title": "Martin house", "clientId": 12, "propertyId": 3456,
  "salePrice": 450000, "commissionPercent": 3, "side": "SELLER" }
```

### Update

PATCH keeps omitted fields and clears a field sent as `null`. To switch from a percent to an amount, send the old
form as `null` in the same request, otherwise both would be set and the request is 400:

```
PATCH /api/transactions/45
{ "commissionPercent": null, "commissionAmount": 13500 }
```

A change of these fields is recorded in the deal history like the other fields
(`Changed: salePrice, commissionPercent, ...`); sending the same amount again (`450000` vs `450000.00`) records
nothing. A closed or cancelled deal can still have its price corrected, as its title can.

### Deal response

`CrmTransactionDTO` gains `salePrice`, `commissionPercent`, `commissionAmount` and `side`, after `closedAt`.

## Open pipeline value

`GET /api/transactions/pipeline` gains two fields:

| Field | Meaning |
|---|---|
| `openPipelineValue` | sum of `salePrice` over the open deals: `PROSPECT`, `VIEWING`, `OFFER`, `UNDER_CONTRACT` (the stages a deal can still leave, `CrmTransactionStage#isOpen`). `0.00` when there is none |
| `openDealsWithoutPrice` | open deals without a `salePrice`; they add nothing to the value, so a non-zero count says the value is partial |

Example: OFFER 450,000, VIEWING 300,000, PROSPECT without price, CLOSED 500,000, CANCELLED 200,000 gives
`openPipelineValue` 750000.00 and `openDealsWithoutPrice` 1. Only the signed-in user's deals count.

```json
{ "total": 5, "stages": { "PROSPECT": 1, "VIEWING": 1, "OFFER": 1, "UNDER_CONTRACT": 0, "CLOSED": 1, "CANCELLED": 1 },
  "openPipelineValue": 750000.00, "openDealsWithoutPrice": 1, "asOf": "2026-12-22T10:00:00Z" }
```

It is the gross value of the deals, not the realtor's expected commission. It is read with the stage counts in the
same single grouped query.

The realtor dashboard tasks-and-pipeline card (`GET /api/dashboards/realtor/tasks-pipeline`) shows the same two
numbers, as `pipeline.openPipelineValue` and `pipeline.openDealsWithoutPrice`, next to its stage counts. It reads
them from the same service, so the card and `GET /api/transactions/pipeline` always agree.

## Database (V73)

`V73__add_crm_transaction_price_commission_side.sql` adds `sale_price NUMERIC(14,2)`,
`commission_percent NUMERIC(5,2)`, `commission_amount NUMERIC(14,2)` and `side VARCHAR(10)` to `crm_transactions`,
all nullable, and CHECK constraints for the same rules (positive bounded price, percent 0-100, amount 0 to
1,000,000,000, never both commission forms, known side). V72 is taken by the SCRUM-122 branch, so this is V73.
Flyway is disabled: apply it by hand before deploying the code, since `ddl-auto: validate` needs the new columns.

## Tests

- `CrmWorkIntegrationTest` (H2, runs V21, V23 and V73): round trip with two decimals, PATCH change / clear /
  commission switch and its history, invalid values, boundary values, pipeline value with open, closed, cancelled,
  unpriced and other-owner deals, CHECK constraints.
- `CrmWorkControllerTest`: JSON binding on create and PATCH, unreadable side or number is 400 before the service,
  service validation errors are 400, pipeline JSON.
- `RealtorDashboardTasksPipelineServiceImplTest`: the dashboard card carries the open pipeline value and the open
  deals without a price, as the pipeline service returns them, and `0.00` / `0` for a user without deals.
