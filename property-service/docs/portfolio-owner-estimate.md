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

## Example

Portfolio 10, January 1 to March 31, one holding: rented, financed, rent $4,200, payment $3,700, no records.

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

- `financials.estimate` added (fields above). Nothing removed; recorded totals unchanged.
- `valuationSource` value `UNAVAILABLE_PENDING_SCRUM_58` renamed to `UNAVAILABLE`.
- `note` texts shortened.

No migration: the rent and payment columns already exist (`portfolio_holdings`, V16).

## Tests

- `PortfolioFinancialSummaryServiceImplTest`: ticket case (12,600 / 11,100 / 1,500), no double counting with
  records, any record (even an expense) blocks the estimate, RENTED and lease rules, CASH, prorated months, holding
  bought after the period, status NONE.
- `PortfolioSummaryRepositoryTest` (H2): the new query reads the owner's holdings only; October with records gives
  NONE, November without records gives the estimate.
- `PortfolioValueSummaryServiceImplTest`, `InvestorValueEquityDebtServiceImplTest`: exact `valuationSource` and note,
  no `SCRUM` in the note.
