# Lender dashboard: collateral and geographic exposure card — `GET /api/dashboards/lender/collateral-exposure`

Story SCRUM-115, part of the lender dashboard (SCRUM-87). Depends on the collateral analysis of SCRUM-180 / SCRUM-181
(`docs/lender-collateral-analysis.md`), parent SCRUM-83.

## What it answers

"Across my organization's applications in progress, how much of the collateral has a value and what is the LTV, where
are the properties, and what do the FEMA sources say about those places?" The card calls the collateral analysis of
each application and adds up the results. It is read-only, computes no risk score and makes no credit decision:
every response carries the disclaimer `Informational only; not a credit decision or approval.`

## Request

```
GET /api/dashboards/lender/collateral-exposure?organizationId={organizationId}
    bearer token with the lender or admin realm role (SCRUM-94)
```

| Parameter | Required | Meaning |
|---|---|---|
| `organizationId` | yes | organization whose applications are summarised; the current user must belong to it |

## Access and ownership

| Case | HTTP |
|---|---|
| no token, or an invalid one | 401 |
| signed in without the lender or admin role | 403 |
| `organizationId` missing, not a number or not positive | 400 |
| unknown organization, or user not a member | 404 (same body, so a non-member cannot tell which) |

Membership is checked first (`LenderOrganizationService.requireAccess`), before any application is read. Only the
applications of that organization are read: another organization's applications are never counted.

## Which applications

- Stages `DRAFT`, `SUBMITTED`, `UNDER_REVIEW`, `APPROVED` and `FUNDED` (`includedStages`). `REJECTED` and `WITHDRAWN`
  are left out: they are no longer an exposure.
- The most recent 200 (highest id first). `totalApplications` is the number in those stages; `analyzedApplications`
  the number analysed; `truncated` is true when there are more than 200.
- An application whose analysis fails (removed while the card was built, or an error such as an unreadable valuation)
  is counted in `failedApplications` and in no other figure; the failure is logged with the application id. One
  application never fails the whole card.
- A snapshot at `generatedAt`, not filtered by date.

## How the figures are built

For each application, `LenderCollateralAnalysisService.analyze` returns the loan amount, the valuation, the LTV and the
geography, exactly as `GET /api/lender/applications/{id}/collateral-analysis`. The card only counts them:

| Field | Built from the analysis of each application |
|---|---|
| `collateral.applicationsWithLtv` / `applicationsWithLimitedLtv` / `applicationsWithoutLtv` | `ltv.status` `AVAILABLE` / `LIMITED` / `UNAVAILABLE` |
| `collateral.loanAmountWithLtv`, `collateralValueWithLtv` | `loanAmount` and `collateral.value` of the applications with an LTV |
| `collateral.aggregateLtvPercent` | `loanAmountWithLtv / collateralValueWithLtv x 100`, two decimals; **null** when no application has an LTV, never 0 |
| `collateral.ltvBands` | `ltv.percent`: `UP_TO_60` (≤ 60), `60_TO_80` (≤ 80), `80_TO_100` (≤ 100), `OVER_100`. Descriptive bands, not approval thresholds |
| `collateral.missingValuation` | first `ltv.reasons` of the applications without an LTV: `NO_COLLATERAL_PROPERTY`, `COLLATERAL_PROPERTY_NOT_FOUND`, `VALUATION_UNAVAILABLE`, `INVALID_VALUATION` |
| `geography.byCounty` | `geography.location` state and county, with the number of applications and their loan amount, most loan amount first. State and county **null** when the property or its location is unknown |
| `geography.riskCoverage` | `geography.status`: `AVAILABLE`, `PARTIAL`, `NO_COVERAGE`, `UNAVAILABLE` |
| `geography.missingCoverage` | each section in `geography.missingCoverage`: `FLOOD`, `HAZARDS`, `STORMS` |
| `riskSummary.flood` | `riskContext.flood.specialFloodHazardArea` (FEMA NFHL): `IN_SPECIAL_FLOOD_HAZARD_AREA` (true), `OUTSIDE_SPECIAL_FLOOD_HAZARD_AREA` (false), `UNKNOWN` (null, no property, no flood map) |
| `riskSummary.hazardRating` | `riskContext.hazards.overallRating` (FEMA National Risk Index of the census tract): `Very High` … `Very Low`, or `UNKNOWN` |

Rules:

- **Reuse, nothing calculated again.** The LTV, the location and the FEMA values are those of the analysis. No
  GeoZentra score or rating is added. NOAA storm events are not summarised (they are lists of events); they stay in
  each application's analysis.
- **Missing data is disclosed, never read as 0 or low risk.** An application without an LTV is counted in
  `applicationsWithoutLtv` with its reason; a missing location is its own `byCounty` line; a missing FEMA value is
  `UNKNOWN`.
- **No approval wording.** The card has no "acceptable", "low risk" or "approved" label and no threshold.
- Every list gives every value in a fixed order, 0 included. A value not listed (for example a new FEMA rating) is
  added at the end.
- `status`: `OK` with at least one application analysed, `EMPTY` without applications, `ERROR` (with `error`) when
  there are applications but none could be analysed; the composed dashboard (SCRUM-117) also uses `ERROR` when it
  cannot load the card.

## Response

```json
{
  "organizationId": 42, "status": "OK", "error": null, "generatedAt": "2026-12-02T10:00:00Z",
  "includedStages": ["DRAFT", "SUBMITTED", "UNDER_REVIEW", "APPROVED", "FUNDED"],
  "totalApplications": 4, "analyzedApplications": 4, "failedApplications": 0, "truncated": false, "currency": "USD",
  "collateral": {
    "applicationsWithLtv": 2, "applicationsWithLimitedLtv": 1, "applicationsWithoutLtv": 1,
    "loanAmountWithLtv": 1000000.00, "collateralValueWithLtv": 1200000.00, "aggregateLtvPercent": 83.33,
    "ltvBands": [
      { "value": "UP_TO_60", "count": 1 }, { "value": "60_TO_80", "count": 1 },
      { "value": "80_TO_100", "count": 0 }, { "value": "OVER_100", "count": 1 }
    ],
    "missingValuation": [
      { "value": "NO_COLLATERAL_PROPERTY", "count": 1 }, { "value": "COLLATERAL_PROPERTY_NOT_FOUND", "count": 0 },
      { "value": "VALUATION_UNAVAILABLE", "count": 0 }, { "value": "INVALID_VALUATION", "count": 0 }
    ]
  },
  "geography": {
    "byCounty": [
      { "state": "FL", "county": "Miami-Dade", "applications": 2, "loanAmount": 500000.00 },
      { "state": "FL", "county": "Broward", "applications": 1, "loanAmount": 500000.00 },
      { "state": null, "county": null, "applications": 1, "loanAmount": 150000.00 }
    ],
    "riskCoverage": [
      { "value": "AVAILABLE", "count": 2 }, { "value": "PARTIAL", "count": 1 },
      { "value": "NO_COVERAGE", "count": 0 }, { "value": "UNAVAILABLE", "count": 1 }
    ],
    "missingCoverage": [ { "value": "FLOOD", "count": 1 }, { "value": "HAZARDS", "count": 0 }, { "value": "STORMS", "count": 0 } ]
  },
  "riskSummary": {
    "flood": [
      { "value": "IN_SPECIAL_FLOOD_HAZARD_AREA", "applications": 1, "loanAmount": 300000.00 },
      { "value": "OUTSIDE_SPECIAL_FLOOD_HAZARD_AREA", "applications": 1, "loanAmount": 500000.00 },
      { "value": "UNKNOWN", "applications": 2, "loanAmount": 350000.00 }
    ],
    "hazardRating": [
      { "value": "Very High", "applications": 0, "loanAmount": 0 },
      { "value": "Relatively High", "applications": 1, "loanAmount": 300000.00 },
      { "value": "Relatively Moderate", "applications": 0, "loanAmount": 0 },
      { "value": "Relatively Low", "applications": 0, "loanAmount": 0 },
      { "value": "Very Low", "applications": 1, "loanAmount": 200000.00 },
      { "value": "UNKNOWN", "applications": 2, "loanAmount": 650000.00 }
    ]
  },
  "note": "Sum of the collateral analysis of each application in progress or funded, as of generatedAt. ...",
  "disclaimer": "Informational only; not a credit decision or approval."
}
```

Without applications in progress: `status` `EMPTY`, `totalApplications` 0, every count 0, `byCounty` empty and
`aggregateLtvPercent` null.

## Implementation

| Layer | File |
|---|---|
| Controller | `controller/LenderDashboardController.java` (`collateralExposure`) |
| Service | `service/LenderCollateralExposureCardService.java`, `service/impl/LenderCollateralExposureCardServiceImpl.java` |
| Repository | `repository/LenderApplicationRepository.java`: `findByOrganizationIdAndStageIn`, `countByOrganizationIdAndStageIn` |
| Reused | `LenderCollateralAnalysisService.analyze` (SCRUM-180 / SCRUM-181), `LenderOrganizationService.requireAccess` |
| DTO | `dto/LenderCollateralExposureCardDTO.java` with nested `Collateral`, `Geography`, `RiskSummary`, `Count`, `Exposure`, `CountyExposure` |

No migration, no security change (`/api/dashboards/lender/**` already requires the lender or admin role).

Cost: one analysis per application (valuation without comparables, location and risk context), at most 200 per call,
without one long transaction. The risk context takes about 0.1–0.3 s per property, so an organization with 200
applications in progress waits about 20–60 s for the card; a few applications take well under a second.

## Tests

`LenderCollateralExposureCardServiceImplTest` (organization, applications and analysis mocked):

| Case | Checks |
|---|---|
| non-member or unknown organization | the 404 of `requireAccess`, no application read |
| no application in progress | `EMPTY`, every count 0, `aggregateLtvPercent` null, only the included stages read |
| applications with and without an LTV | counts by LTV status, totals and aggregate LTV of the applications with an LTV only, reasons of the others |
| LTV bands | 60, 80 and 100 in the lower band; 60.01, 80.01 and 100.01 in the next |
| geography and FEMA values | counties by loan amount with a `null` line for an unknown location, risk coverage, missing sections, flood zone and rating as published, `UNKNOWN` when missing, an unlisted rating added at the end |
| more than 200 applications | the 200 most recent read, `truncated` |
| one analysis fails (404 or an error) | counted in `failedApplications`, in no other figure; the others are counted; `OK` |
| every analysis fails | `ERROR` with `error`, every count 0 |

`LenderDashboardControllerTest.CollateralExposureTest`: 200 with the card of the current user, 400 when
`organizationId` is missing, not a number or rejected, 404 for a non-member.

## Manual checks (Postman)

`docs/postman/SCRUM-115-lender-collateral-exposure.postman_collection.json`. Run the folders in order. Variables:
`baseUrl`, `keycloakUrl`, `clientIdKc`, users A and B with the lender role (A owns a new organization, B is not a
member and creates its own), user C without the lender role, and the property ids of the SCRUM-127 checks: `idFull`,
`idPartial`, `idNoParcel`. Passwords stay empty in the file.

| # | Case | Expected |
|---|---|---|
| 1 | new organization, no application | 200, `EMPTY`, every count 0, `aggregateLtvPercent` null |
| 2 | setup: 5 applications of A in progress (870000 in all), 1 withdrawn; B's organization with 1 application (999000) | 201 / 200 |
| 3 | A's organization | 200, `OK`, 5 applications (not the withdrawn one), loan total 870000 (B's not in it), each application counted once, aggregate LTV = loans / values |
| 4 | missing data | `NO_COLLATERAL_PROPERTY` 1, `COLLATERAL_PROPERTY_NOT_FOUND` 1, a `null` county line, `UNKNOWN` flood and rating, missing sections counted; no approval wording |
| 5 | `organizationId` missing, 0, -1, `abc` | 400 |
| 6a | no token | 401 |
| 6b | user without the lender role | 403 |
| 6c | user B on A's organization | 404, no figures |
| 6d | unknown organization | 404 |
| 6e | user B on B's organization | 200, only B's application |
