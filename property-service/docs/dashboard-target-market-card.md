# User dashboard, target-market card — `GET /api/dashboards/user/target-market`

Target-market card of the normal-user dashboard (SCRUM-84 / SCRUM-100): the market summary of a county saved in the
current user's preferences. The summary is the one of `GET /api/markets/COUNTY-{fips}/summary`
(SCRUM-136, `docs/market-summary.md`), unchanged; the card computes no statistic and never guesses a market.

Authentication: `Authorization: Bearer <token>` is **required**. The user is taken from the token; there is no user
parameter, so a caller can only ever see their own card.

## Where the target market comes from

The target counties are the `targetLocations` the user saves with `PUT /api/users/me/preferences` (at most 20, in the
user's order). Preferences hold counties only, so the card never shows a ZIP or a state.

## Request

| Part | Name | Type | Required | Meaning |
|---|---|---|---|---|
| query | `countyId` | positive integer | no | one of **my** saved target counties (the `countyId` of `targetMarkets`); the first saved county when omitted |

The market period and the providers are the defaults of the market summary. For another period or provider, use
`GET /api/markets/COUNTY-{fips}/summary`.

## Response

`200 OK` with:

| Field | Meaning |
|---|---|
| `scope` | whose target market the card shows; always `CURRENT_USER` |
| `generatedAt` | server time at which the card was built |
| `status` | `OK`, or `UNAVAILABLE`; `ERROR` is reserved for the composed dashboard (SCRUM-102) |
| `unavailableReason` | why the card is `UNAVAILABLE` (below); `null` otherwise |
| `error` | the same reason as a readable sentence; `null` when `status` is `OK` |
| `targetMarket` | the county shown: `countyId`, `countyName`, `stateCode`, `stateName`; `null` when none is saved |
| `targetMarkets` | every saved target county, in the user's order; `[]` when none is saved |
| `periodFrom`, `periodTo` | market period: the one of the sales and listings, or of the inventory and demand when there is none; `null` when neither has one, even on an `OK` card (for example when the only evidence is rents, as on production today) |
| `latestDataDate` | freshness: newest day covered by the data of any section |
| `summary` | the market summary, unchanged; each section has its own status, source, dates and coverage |

| `status` | `unavailableReason` | When |
|---|---|---|
| `OK` | `null` | the county has evidence, even partial or thin: `summary.status` is `COMPLETE`, `PARTIAL` or `INSUFFICIENT_DATA` |
| `UNAVAILABLE` | `NO_TARGET_MARKET` | no target county is saved |
| `UNAVAILABLE` | `MARKET_NOT_SUPPORTED` | the county has no FIPS code (`counties.fips_code`), so no evidence can be looked up |
| `UNAVAILABLE` | `NO_MARKET_DATA` | the market summary of the county is `NO_DATA` |

An `UNAVAILABLE` card has `periodFrom`, `periodTo`, `latestDataDate` and `summary` at `null`, never zero.

A rent section can be older than `periodFrom` (achieved rents cover five years): read its own dates in
`summary.sections`.

### Examples

Shortened, with illustrative values.

A user with two target counties:

```json
{
  "scope": "CURRENT_USER", "generatedAt": "2026-12-14T10:15:30", "status": "OK",
  "unavailableReason": null, "error": null,
  "targetMarket": { "countyId": 49, "countyName": "Palm Beach", "stateCode": "FL", "stateName": "Florida" },
  "targetMarkets": [
    { "countyId": 49, "countyName": "Palm Beach", "stateCode": "FL", "stateName": "Florida" },
    { "countyId": 22, "countyName": "Liberty", "stateCode": "FL", "stateName": "Florida" }
  ],
  "periodFrom": "2025-11-01", "periodTo": "2026-10-31", "latestDataDate": "2026-10-31",
  "summary": { "marketId": "COUNTY-12099", "status": "PARTIAL", "sections": [], "...": "docs/market-summary.md" }
}
```

A user without a target county:

```json
{
  "scope": "CURRENT_USER", "generatedAt": "2026-12-14T10:15:30", "status": "UNAVAILABLE",
  "unavailableReason": "NO_TARGET_MARKET", "error": "No target county is saved in your preferences",
  "targetMarket": null, "targetMarkets": [],
  "periodFrom": null, "periodTo": null, "latestDataDate": null, "summary": null
}
```

## Errors

| Case | Status | `message` |
|---|---|---|
| no or invalid token | `401` | |
| `countyId` below 1 | `400` | `countyId must be positive, got 0` |
| `countyId` not a number | `400` | `countyId: invalid value` |
| `countyId` not in my saved target counties, whether or not the county exists | `404` | `Target market not found` |

Errors use the format of `docs/error-responses.md`.

## Implementation

`UserDashboardTargetMarketController` → `UserDashboardTargetMarketService` (`UserDashboardTargetMarketServiceImpl`) →
`UserProfileService.getPreferences()` for the caller's counties, `CountyRepository.findFipsCodeById` for the FIPS code,
then `MarketSummaryService.getSummary`. Not transactional: each of these services uses its own transaction. DTO:
`TargetMarketCardDTO`. No schema change, and no new security rule: `/api/dashboards/user/**` already needs a login.

## Verification

**Automated:** `UserDashboardTargetMarketServiceImplTest`, `UserDashboardTargetMarketControllerTest` and
`SecurityPolicyTest` (401 without a token).

**Manual (Postman):** `docs/postman/SCRUM-100-dashboard-target-market.postman_collection.json`, 23 requests with two
users: no target county, first and chosen county, same sections as the market summary endpoint, county without
evidence, ownership (user B gets 404 for a county only user A saved), invalid input, no token. It needs a county with
evidence (`dataCounty` / `dataFips`; the SCRUM-135 test rows give Palm Beach, 12099, local test databases only) and one
without any, rents, population and employment included (`emptyCounty`). The preferences of both users are restored at
the end. Not yet run against a server.
