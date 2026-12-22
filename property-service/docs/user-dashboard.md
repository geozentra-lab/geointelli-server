# User dashboard — `GET /api/dashboards/user`

Ticket SCRUM-102 (parent SCRUM-84 "Deliver the normal-user dashboard"). Returns every card of the current user in one
response. It calculates nothing: each card is the response of its existing service, unchanged, and keeps its own
endpoint.

| Field | Content | Same as |
|---|---|---|
| `favorites` | favorite count and newest favorites | `GET /api/dashboards/user/favorites` (`docs/dashboard-favorites-card.md`) |
| `savedSearches` | saved-search count and newest ones; no search is executed | `.../saved-searches` (`docs/dashboard-saved-searches-card.md`) |
| `alerts` | alert **rules**, active and paused; notifications are not counted | `.../alerts` (`docs/dashboard-alerts-card.md`) |
| `recommendations` | properties of my saved target counties | `GET /api/recommendations` |
| `affordability` | estimate for the inputs given | `.../affordability` |
| `targetMarket` | market summary of my target county, with its period | `.../target-market` (`docs/dashboard-target-market-card.md`) |
| `activity` | newest changes to my own records | `.../activity` (`docs/dashboard-activity-card.md`) |

`recommendations` is the response of the shared service (SCRUM-77) itself: it has its own statuses (`NO_PREFERENCES`,
`LOCATION_REQUIRED`, `NO_MATCHES`, `PARTIAL`, `READY`) and explains its limits in `limitations`.

No migration.

## Access

`Authorization: Bearer <token>` of any signed-in account, whatever its role. The user always comes from the token and no
`userId` is accepted, so a caller, admin included, only sees their own data.

## Request

Every parameter is optional.

| Parameter | Rule | Used by |
|---|---|---|
| `limit` | 1 to 20, default 5 | the list of favorites, saved searches, alerts, recommendations and activity |
| `countyId` | one of my saved target counties; the first one when omitted | `targetMarket` |
| `annualGrossIncome`, `monthlyDebtPayments`, `downPayment`, `annualInterestRate`, `loanTermYears` | the five required inputs of the estimate | `affordability` |
| `annualPropertyTax`, `annualHomeInsurance`, `monthlyHoaFees` | optional inputs of the estimate | `affordability` |

Without the five required inputs `affordability` is `INCOMPLETE` and names the missing ones: no salary, debt, rate or
HOA value is assumed.

## Response

`200 OK`:

| Field | Meaning |
|---|---|
| `scope` | always `CURRENT_USER` |
| `generatedAt` | when the dashboard was built (UTC); each card has its own `generatedAt` |
| `status` | `OK`: every card loaded, even if some are empty. `PARTIAL`: some cards could not be loaded |
| `failedCards` | names of the cards that could not be loaded; empty when `OK` |
| `limit` | the limit applied |
| the seven cards | see above; a card in `failedCards` has `status: ERROR`, except `recommendations`, which is `null` |

A card that could not be loaded keeps its place with `status: ERROR` and the same `error` for every card: `This card
could not be loaded; the other cards are not affected.` The cause is written to the log, never to the response. Such a
card has its `scope`, its `generatedAt` (the time of the dashboard, in server time like every card) and, if it has one,
the `limit` asked for. Its lists and objects are `null` (`recent`, `missingInputs`, `affordability`, `targetMarkets`,
`summary`, ...). Its counts (`count`, `activeCount`, `pausedCount`) cannot be `null` and are `0`, which means nothing
here: read `status` first and never show the figures of an `ERROR` card.

`recommendations` is the response of the shared recommendation service, which has no `ERROR` status: when it cannot be
loaded it is `null` and named in `failedCards`.

Empty data is different: a user without favorites gets `count: 0` and `recent: []`, `status: OK`, and the dashboard is
`OK`. A card that answers `UNAVAILABLE` (`targetMarket`) or `INCOMPLETE` (`affordability`) loaded correctly and is not a
failed card.

New user, shortened:

```json
{
  "scope": "CURRENT_USER",
  "generatedAt": "2026-12-18T10:00:00Z",
  "status": "OK",
  "failedCards": [],
  "limit": 5,
  "favorites": { "status": "OK", "count": 0, "limit": 5, "recent": [] },
  "savedSearches": { "status": "OK", "count": 0, "limit": 5, "recent": [] },
  "alerts": { "status": "OK", "count": 0, "activeCount": 0, "pausedCount": 0, "limit": 5, "recent": [] },
  "recommendations": { "status": "NO_PREFERENCES", "limit": 5, "content": [] },
  "affordability": { "status": "INCOMPLETE", "missingInputs": ["annualGrossIncome", "monthlyDebtPayments", "downPayment", "annualInterestRate", "loanTermYears"] },
  "targetMarket": { "status": "UNAVAILABLE", "unavailableReason": "NO_TARGET_MARKET", "summary": null },
  "activity": { "status": "OK", "limit": 5, "recent": [] }
}
```

Two cards failed, shortened; the other five cards as usual:

```json
{
  "scope": "CURRENT_USER",
  "generatedAt": "2026-12-18T10:00:00Z",
  "status": "PARTIAL",
  "failedCards": ["targetMarket", "recommendations"],
  "limit": 5,
  "targetMarket": {
    "scope": "CURRENT_USER",
    "generatedAt": [2026, 12, 18, 10, 0, 0, 0],
    "status": "ERROR",
    "unavailableReason": null,
    "error": "This card could not be loaded; the other cards are not affected.",
    "targetMarket": null,
    "targetMarkets": null,
    "periodFrom": null,
    "periodTo": null,
    "latestDataDate": null,
    "summary": null
  },
  "recommendations": null
}
```

A failed `favorites` card, for comparison:

```json
{ "scope": "CURRENT_USER", "generatedAt": [2026, 12, 18, 10, 0, 0, 0], "status": "ERROR",
  "error": "This card could not be loaded; the other cards are not affected.", "count": 0, "limit": 5, "recent": null }
```

## Errors

Body `{ "status", "error", "message", "timestamp" }`.

| Case | Status |
|---|---|
| `limit` outside 1 to 20, `countyId` below 1, an affordability input out of range, or a value that is not a number | `400` |
| No token, or an invalid one | `401`, empty body |
| `countyId` is not one of my saved target counties, whether or not it exists | `404` `Target market not found` |
| None of the six cards that read stored data could be loaded | `503` `The user dashboard is temporarily unavailable` |

## Manual checks

`docs/postman/SCRUM-102-user-dashboard.postman_collection.json`, on a local test database, with two test users A and B.
Set their passwords in Postman and never commit them. The collection creates one saved search for user A and deletes it
at the end.

| # | Check | Expected |
|---|---|---|
| 01, 02 | Tokens of users A and B | `200` |
| 03 | Dashboard of user B, kept for check 09 | `200`; an empty card has count 0 and an empty list |
| 04 | Setup: user A saves a search | created |
| 05 | Dashboard of user A | `200 OK`, seven cards, none `ERROR`, at most 5 items per list, the new search, affordability `INCOMPLETE` |
| 06 | Saved-search card alone | the same card as in 05 |
| 07 | `limit=1` | at most 1 item per list, same count |
| 08 | The five affordability inputs | affordability `OK` |
| 09 | Ownership: dashboard of user B | unchanged since 03; no record of user A |
| 10 | `countyId` not in my preferences | `404` |
| 11 to 15 | `limit` = `0`, `21`, `abc`; `countyId=0`; `annualGrossIncome=-1` | `400` |
| 16, 17 | No token, invalid token | `401` |
| 18 | Cleanup: delete the saved search | deleted |

Partial error, by hand on a **local test database only**: rename a table, call the dashboard, then rename it back.

```sql
ALTER TABLE alert_rules RENAME TO alert_rules_off;
-- GET /api/dashboards/user: 200 PARTIAL, failedCards alerts and activity (activity also reads the rules);
-- both cards have status ERROR and the generic error, without the database message
ALTER TABLE alert_rules_off RENAME TO alert_rules;
```
