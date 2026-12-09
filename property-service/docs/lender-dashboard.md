# Lender dashboard — `GET /api/dashboards/lender`

Story SCRUM-117, part of the lender dashboard (SCRUM-87). It returns the four lender cards of one organization in one
response:

| Field | Card | Story | Own endpoint |
|---|---|---|---|
| `applicationPipeline` | applications by current stage | SCRUM-113 | `/api/dashboards/lender/application-pipeline` |
| `approvedFunded` | approved, funded and loan mix over a period | SCRUM-114 | `/api/dashboards/lender/approved-funded` |
| `collateralExposure` | collateral, LTV and geographic exposure | SCRUM-115 | `/api/dashboards/lender/collateral-exposure` |
| `mortgageContext` | mortgage calculation for the inputs given | SCRUM-116 | `/api/dashboards/lender/mortgage-context` |

Nothing is recalculated: each card is the response of its own service (`LenderApplicationPipelineCardService`,
`LenderApprovedFundedService`, `LenderCollateralExposureCardService`, `LenderDashboardMortgageContextService`),
unchanged. The dashboard is read-only. See each card's doc for its fields
([pipeline](lender-application-pipeline-card.md), [collateral](lender-collateral-exposure-card.md)).

## Request

```
GET /api/dashboards/lender?organizationId={id}[&fromDate=yyyy-MM-dd&toDate=yyyy-MM-dd][&price=...&downPayment=...]
    bearer token with the lender or admin realm role (SCRUM-94)
```

| Parameter | Required | Meaning |
|---|---|---|
| `organizationId` | yes | organization of every card; the current user must belong to it |
| `fromDate`, `toDate` | no | period of the approved and funded card (UTC days, both included); both or none (the current UTC month) |
| `price`, `downPayment`, `annualInterestRate`, `loanTermYears`, `annualPropertyTax`, `annualHomeInsurance`, `monthlyHoaFees` | no | inputs of the mortgage context card, the same as `/mortgage-context`; without any, the card is `UNAVAILABLE` |

- **Scope:** the same `organizationId` is passed to the three organization cards, so they all cover the same
  organization. Only its applications are read; another organization's applications are never counted.
- **Period:** only the approved and funded card uses a period, with that card's rules: both dates or none,
  `fromDate` not after `toDate`, from 1900-01-01 to 9999-12-31. The pipeline and collateral cards show the current
  state; `period` in the response is the one the approved and funded card used.
- **Mortgage:** the card reads no record. It uses only the inputs given and no live rate.

## Order of the checks

1. `organizationId`, the period and the mortgage inputs are checked first. An invalid value fails the **whole**
   request with 400; no card is loaded.
2. The current user must be a member of the organization (`LenderOrganizationService.requireAccess`). Otherwise the
   whole request fails with 404, the same for a missing organization; no card is loaded.
3. Then each organization card is loaded on its own (see below).

## Partial failures

When one card cannot be loaded (for example a database error), the other cards are kept:

- the failed card keeps its place with `status: ERROR`, a generic `error` message, `organizationId` and `generatedAt`;
  its other fields are **null**, the counts too (`totalApplications`, `analyzedApplications`, `approved`, `funded`,
  ...: unknown, never 0). The technical cause is written to the service log, not sent to the client;
- its name is added to `failedCards`;
- the dashboard `status` is `PARTIAL`.

The collateral card is also `ERROR` when none of its applications could be analysed (SCRUM-115); it then keeps its own
counts and is listed in `failedCards` too.

When **none of the three organization cards** can be loaded, there is nothing to show: the request fails with `503`
and the generic message `The lender dashboard is temporarily unavailable`. The mortgage card alone is not a dashboard:
it only repeats the inputs given.

The dashboard service is not transactional on purpose, so no card shares a transaction with another and one failing
card cannot roll back the others. Each card service runs in its own read-only transaction. The cards are read one
after another, not as one snapshot: an application changed while the dashboard is being built can appear in a later
card and not in an earlier one.

## Response

```
{
  "organizationId": 42,
  "organizationName": "Sunshine Lending",
  "status": "PARTIAL",
  "failedCards": [ "collateralExposure" ],
  "generatedAt": "2026-12-09T10:00:00Z",
  "period": { "fromDate": "2026-12-01", "toDate": "2026-12-31", "timeZone": "UTC" },
  "applicationPipeline": { "organizationId": 42, "status": "OK", "totalApplications": 3, "stages": [ ... ], ... },
  "approvedFunded":      { "organizationId": 42, "status": "OK", "period": { ... same period ... },
                           "approved": { "count": 2, "totalAmount": 370000.00 }, "funded": { ... }, ... },
  "collateralExposure":  { "organizationId": 42, "status": "ERROR",
                           "error": "This card could not be loaded; the other cards are not affected.",
                           "generatedAt": "2026-12-09T10:00:00Z", "totalApplications": null,
                           "analyzedApplications": null, "collateral": null, ...,
                           "disclaimer": "Informational only; not a credit decision or approval." },
  "mortgageContext":     { "scope": "SUPPLIED_INPUTS", "status": "UNAVAILABLE", "error": "No mortgage inputs supplied", ... },
  "note": "The four lender cards for the same organization, ..."
}
```

## Status

| `status` | When |
|---|---|
| `OK` | every card loaded, at least one has data (an organization card not `EMPTY`, or a mortgage calculation) |
| `EMPTY` | every card loaded, the three organization cards are `EMPTY` and no mortgage input was given |
| `PARTIAL` | at least one card failed (`failedCards`); the others are kept |

When the three organization cards fail, the response is `503`, not a dashboard (see above).

## Empty and missing data

| Situation | Response |
|---|---|
| organization without applications, no mortgage input | 200 `EMPTY`; pipeline, approved and funded, collateral `EMPTY`; mortgage `UNAVAILABLE` |
| applications, none approved or funded in the period | 200 `OK`; approved and funded card `EMPTY` with counts 0 (a real result) |
| collateral without a value or risk data | 200; the collateral card counts it apart (`missingValuation`, `UNKNOWN`), never as 0 or low risk |
| a card fails | 200 `PARTIAL`; that card `ERROR` with null figures |
| the three organization cards fail | 503 |

Missing data is never shown as 0: each card keeps its own rules, and a failed card has null figures.

## Access and errors

| Response | When |
|---|---|
| 200 | the dashboard (`OK`, `EMPTY` or `PARTIAL`) |
| 400 | `organizationId` missing, not a number or not positive; a date not `yyyy-MM-dd`; only one date; `fromDate` after `toDate`; a date outside 1900-01-01 to 9999-12-31; mortgage inputs partial, out of range or a down payment above the price |
| 401 | no bearer token, or an invalid one |
| 403 | signed in without the lender or admin role |
| 404 | the organization does not exist or the user is not a member (same body) |
| 503 | none of the three organization cards could be loaded |

Errors use the shared `ApiError` body ([error-responses.md](error-responses.md)):

```
{ "status": 404, "error": "404 NOT_FOUND", "message": "Organization not found", "timestamp": "..." }
```

## Code

* `LenderDashboardController.dashboard` — the endpoint.
* `LenderDashboardService` / `LenderDashboardServiceImpl` — the checks, the cards and the statuses.
* `LenderApprovedFundedService.resolvePeriod` — the period rules, shared with the approved and funded card.
* Tests: `LenderDashboardServiceImplTest` (scope and period passed to every card, ERROR cards with null figures,
  PARTIAL, 503, input and membership checked before any card, not transactional) and `DashboardTest` in
  `LenderDashboardControllerTest` (binding, 400, 404, 503).
## Manual checks

Postman collection: `docs/postman/SCRUM-117-lender-dashboard.postman_collection.json` (39 requests). Run the folders in
order with the Collection Runner. It needs a running service, a Keycloak realm, three users (A and B with the lender
role, C without) and one existing property id (`idFull`). Each run creates its own organizations, so it can be
repeated.

| Folder | Checks |
|---|---|
| 1. Empty data | new organization: 200 `EMPTY`, every card `EMPTY`, mortgage `UNAVAILABLE`, current month period |
| 2. Setup | A: one funded, one approved and one draft application; B: its own organization and application |
| 3. Success | 200 `OK`; each card identical to its own endpoint; mortgage inputs; a period without approvals |
| 4. Invalid input | the 400 cases above; an invalid period is a 400 before the membership check |
| 5. Ownership and roles | 401, 403, 404 for a non-member and an unknown organization (no card in the body), B sees only its own application |

A card failure cannot be caused from Postman without breaking the database. To see `PARTIAL` locally, run the service
in the debugger with a breakpoint in one card service (for example `LenderCollateralExposureCardServiceImpl.getCard`),
throw an exception from the breakpoint (IntelliJ: right click the frame, "Throw Exception",
`new RuntimeException("test")`) and let the request finish: the other cards are returned, the failed card has status
`ERROR` with null figures and is listed in `failedCards`. Do the same in the three organization card services to see
the `503`.
