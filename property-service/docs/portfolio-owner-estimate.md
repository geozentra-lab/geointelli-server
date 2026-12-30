# Portfolio summary: owner-reported estimate and valuationSource (SCRUM-244)

`GET /api/portfolios/{id}/summary`

## Problem

A holding had a monthly rent ($4,200) and a loan payment ($3,700) on its holding form, but the portfolio income and
cash flow stayed $0 until monthly financial records were added: the summary only reads
`holding_financial_records`.

`valuationSource` also returned `UNAVAILABLE_PENDING_SCRUM_58`, a ticket number in an API value.

## Decision (product owner)

The rent and loan payment entered on the holding count **only** for holdings with no financial record in the period,
in a separate block labelled `OWNER_REPORTED_ESTIMATE`. They are never added to the recorded totals, so the investor
always sees what was really recorded.

## Rules

| Rule | Detail |
|---|---|
| Which holdings | Holdings with **no** record of any category in the period. A holding with any record keeps its recorded figures only, so nothing is counted twice. |
| Rent (`rentIncome`) | `monthlyRent` of a `RENTED` holding, on or after `acquisitionDate` and inside the lease (`leaseStartDate`, `leaseEndDate`); a missing date does not limit it. |
| Loan payment (`loanPayments`) | `monthlyPayment` of a holding that is not `CASH`, on or after `acquisitionDate`. |
| Partial months | Prorated by day (same rule as the investor income card, SCRUM-104). |
| Ownership | Amounts times the current ownership share, rounded to cents per holding. |
| `cashFlow` | `rentIncome - loanPayments`. Only the loan payment is an expense: taxes, insurance and repairs are not estimated. |
| `status` | `ESTIMATED` when at least one holding gets an amount, otherwise `NONE` (amounts `0.00`). |
| `holdingsWithoutRent` | Estimated holdings whose loan payment is counted but whose rent is unknown: occupancy `UNKNOWN`, or `RENTED` without a `monthlyRent`. Their rent is missing from `cashFlow`, so a negative cash flow is not complete. A `VACANT` or `OWNER_OCCUPIED` holding, or a rented one whose lease is outside the period, is not counted: it has no rent to miss. |
| `holdingsWithoutAcquisitionDate` | Estimated holdings without an `acquisitionDate`: their estimate starts at `fromDate`. |
| `note` | Always starts with the sentence of the example below; one more sentence for each of the two counts above that is not 0. |

## Incomplete estimates

The two counts above say when the estimate cannot be complete; the note says it in words:

| Case | Example note (after the first sentence) |
|---|---|
| `holdingsWithoutRent` = 1 | `1 property has a loan payment but no rent entered, so this cash flow does not include their rent.` |
| `holdingsWithoutAcquisitionDate` = 2 | `2 properties have no purchase date, so the estimate starts at the beginning of the period.` |

Example: a financed holding with occupancy `UNKNOWN` (the default) and a $3,700 payment, January to March: `rentIncome`
0.00, `loanPayments` 11,100.00, `cashFlow` -11,100.00, `holdingsWithoutRent` 1. The client should show the cash flow
as incomplete, not as an $11,100 loss.

## Example

Portfolio 10, January 1 to March 31, one holding bought in 2025: rented, financed, rent $4,200, payment $3,700, no
records.

```json
"financials": {
  "status": "EMPTY", "basis": "ACTUAL_RECORDED_CASH",
  "income": 0.00, "expenses": 0.00, "cashFlow": 0.00,
  "...": "...",
  "estimate": {
    "status": "ESTIMATED",
    "basis": "OWNER_REPORTED_ESTIMATE",
    "rentIncome": 12600.00,
    "loanPayments": 11100.00,
    "cashFlow": 1500.00,
    "estimatedHoldings": 1,
    "holdingsWithoutRecords": 1,
    "holdingsWithoutRent": 0,
    "holdingsWithoutAcquisitionDate": 0,
    "note": "Estimated from the rent and loan payment you entered, for properties without records in this period."
  }
}
```

## valuationSource and notes

| Field | Before | After |
|---|---|---|
| `valuationAndDebt.valuationSource` (and the investor value card) | `UNAVAILABLE_PENDING_SCRUM_58` | `UNAVAILABLE` |
| `valuationAndDebt.note` (and the investor value card `note`) | long technical text with ticket numbers | `Based on available estimates and your ownership share.` |

The detailed rules moved to the Swagger description of the endpoint. `SUPPORTED_VALUATION_SERVICE` is unchanged.

## API change (property-client)

- `financials.estimate` added (fields above, including `holdingsWithoutRent` and `holdingsWithoutAcquisitionDate`).
  Nothing removed; recorded totals unchanged. When `holdingsWithoutRent` is above 0, show the estimated cash flow as
  incomplete; show `estimate.note` as is.
- `valuationSource` value `UNAVAILABLE_PENDING_SCRUM_58` renamed to `UNAVAILABLE`.
- `note` texts shortened. `financials.note` now says the recorded totals hold recorded cash only and the estimate is
  shown separately.

No migration: the rent and payment columns already exist (`portfolio_holdings`, V16).

## Tests

- `PortfolioFinancialSummaryServiceImplTest`: ticket case (12,600 / 11,100 / 1,500), no double counting with
  records, any record (even an expense) blocks the estimate, RENTED and lease rules, CASH, prorated months, holding
  bought after the period, status NONE, a rented holding without rent and an UNKNOWN occupancy with a loan payment
  (`holdingsWithoutRent`, negative cash flow flagged in the note), vacant, owner-occupied and ended leases not
  counted, holdings without an acquisition date, the short note when nothing is missing, and the recorded
  `financials.note`.
- `PortfolioSummaryRepositoryTest` (H2): the new query reads the owner's holdings only; October with records gives
  NONE, November without records gives the estimate and its two counts.
- `PortfolioValueSummaryServiceImplTest`, `InvestorValueEquityDebtServiceImplTest`: exact `valuationSource` and note,
  no `SCRUM` in the note.
