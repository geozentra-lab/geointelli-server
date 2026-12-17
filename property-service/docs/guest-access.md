# Guest access (SCRUM-212)

A visitor without an account uses the same discovery and analysis features as a signed-in user: property search and
details, images, map layers and parcels, location context, valuation, history and forecast, comparables, market,
economic and rent evidence, and the standalone mortgage and affordability calculations. Everything that needs an
identified user (favorites, saved searches, alerts, profile, onboarding, recommendations, the user dashboard,
contact requests, notifications) still needs a login, and professional and admin features keep their roles
(SCRUM-94; the role contract is `src/main/resources/contracts/permissions.postman_collection.json`).

The routes are in `SecurityConfig` (`GUEST_READS`, `GUEST_READ_ONLY_POSTS`), each with its method; no route group
holding a personal or operational endpoint is opened.

## Tokens

| Request | Result |
|---|---|
| No `Authorization` header | guest: guest routes answer as for a user; every other route 401 |
| Valid bearer token | signed-in: unchanged, guest routes included |
| Invalid, expired or subject-less bearer token | 401 on every route, guest routes included: a supplied token is always validated |

So the frontend must not send a stale token: on 401 from a guest route it refreshes the token, or drops it and
retries as a guest.

## Endpoint matrix

### GUEST: no token needed

| Method | Path | Notes |
|---|---|---|
| GET | `/api/properties/search` | |
| GET | `/api/properties/{folio}?countyId=` | |
| GET | `/api/properties/id/{id}` and `/children`, `/extra-features` | |
| GET | `/api/properties/id/{id}/valuation`, `/valuations`, `/forecast`, `/price-divergence` | stored valuations only |
| GET | `/api/properties/id/{id}/comparables`, `/comparables/candidates` | |
| GET | `/api/properties/id/{id}/location-intelligence` and `/schools`, `/transport`, `/risk`, `/crime` | |
| GET | `/api/properties/{propertyId}/favorite` | **false for a guest**, no account read or created; the stored answer when signed in |
| GET | `/api/images/property/{propertyId}` | |
| GET | `/api/predictions/bypropertyid` | |
| GET | `/api/addresses/search`, `/api/addresses/suggest` | |
| GET | `/api/parcels`, `/api/parcels/byfolio` | |
| GET | `/api/locations/states`, `/states/boundaries`, `/counties`, `/counties/boundaries` | |
| GET | `/api/locations/counties/crime-scores`, `/api/locations/counties/{countyId}/crime-score` | |
| GET | `/api/map/layers`, `/api/map/layers/{layerId}/features`, `/api/map/heatmap` | |
| GET | `/api/search/suggest` | |
| GET | `/api/market-evidence`, `/api/market-statistics/area-summary`, `/api/market-statistics/inventory-demand` | |
| GET | `/api/economic-indicators`, `/api/economic-indicators/{code}/observations` | |
| GET | `/api/rent-evidence` | |

**Read-only POST exceptions** (classified by behavior: the body carries inputs or IDs, nothing is stored):

| Method | Path | What it does |
|---|---|---|
| POST | `/api/properties/compare` | reads 2 to 5 properties side by side |
| POST | `/api/calculations/mortgage` | pure calculation from the body |
| POST | `/api/calculations/affordability` | pure calculation from the body |
| POST | `/api/property-school-analysis/bulk` | stored school analysis of the given IDs |
| POST | `/api/property-transportation-analysis/bulk` | stored transport analysis of the given IDs |
| POST | `/api/predictions/bulk` | stored predictions of the given IDs |

Validation, missing records and missing data answer as for a user (400, 404, `NO_DATA`).

### LOGIN: any signed-in account (401 without a token)

| Method | Path | Why |
|---|---|---|
| GET | `/api/properties/favorites` | the caller's favorites |
| POST, DELETE | `/api/properties/{propertyId}/favorite` | changes the caller's favorites |
| GET | `/api/properties/external/{folio}` | live call to the Miami-Dade property API (outbound, kept behind login) |
| all | `/api/users/me/**` | profile, preferences, entitlements, onboarding, realtor license, role requests |
| all | `/api/saved-searches/**` | saved searches, including running one (`/{id}/results`) |
| all | `/api/alerts/**` | alert rules, monitoring, evaluation |
| all | `/api/contact-requests/**` | contact requests, including the professionals directory |
| GET | `/api/recommendations` | personal recommendations |
| GET | `/api/dashboards/user/**` | favorites, saved searches, alerts, activity, affordability, target-market cards |
| GET | notification-service `/api/notifications` | the caller's notifications |
| PATCH | notification-service `/api/notifications/{id}` | marks the caller's notification read |
| GET, PUT | notification-service `/api/notifications/preferences` | the caller's notification preferences |

Personal routes act on the user of the token only; no route takes a user ID that a guest could supply.
Ownership and organization checks (SCRUM-196) are unchanged.

### ROLE: unchanged (401 without a token, 403 without the role)

| Role | Routes |
|---|---|
| INVESTOR or ADMIN | `/api/portfolios/**`, `/api/scenarios/**`, `/api/dashboards/investor/**`, `/api/opportunities`, `/api/properties/id/{id}/opportunity-score`, `/api/calculations/investment` |
| REALTOR or ADMIN | `/api/clients/**`, `/api/leads/**`, `/api/tasks/**`, `/api/transactions/**`, `/api/crm/**`, `/api/dashboards/realtor/**` |
| LENDER or ADMIN | `/api/lender/**`, `/api/dashboards/lender/**` |
| ADMIN | `/api/admin/**`, `/api/ingestion/**`, `/api/images/import/**`, `/api/properties/images/backfill/**`, school and transport `assign`, `calculate-all` and `calculate-property-score` |

### PUBLIC and the rest

Swagger UI, API descriptions and health stay public. Any other route, and any other method on a guest path, is
denied: 401 for a guest, 403 for a signed-in account.

## No guest state

None of the guest routes resolves or creates the current user: only `CurrentUserService` reads the token's user
and creates the account on first use, and the only guest route that calls it, the favorite flag, first asks
`CurrentUserService.isSignedIn()` and answers false for a guest. There is no view or activity tracking on the
property reads, so a guest request writes no account, favorite, saved search, alert, notification or other
personal row.

## Frontend login boundary

Works without login: search (map and list), the property page and all its sections, map layers, heatmap and area
summary, recorded sales, comparables, compare, and the mortgage and affordability calculators. Render the favorite
heart from `GET /api/properties/{id}/favorite` (false for a guest).

Ask for login before: toggling a favorite or opening favorites, saving or running a saved search, creating alerts,
contacting a professional (and listing professionals), recommendations, the user dashboard, profile, preferences,
onboarding, role requests, notifications, and every professional or admin page. Send no `Authorization` header when
signed out; a stale token gets 401 even on guest routes.

## Swagger and Postman

* Swagger still declares the bearer scheme globally; guest routes work from "Try it out" without authorizing.
* `docs/postman/SCRUM-212-guest-access.postman_collection.json`: guest calls without auth, personal and role calls
  without auth (401), an invalid token on a guest route (401), and the signed-in calls with `{{access_token}}`.
* The SCRUM-94 contract collection's "Missing token" folder now checks personal routes, and a guest folder checks the
  former baseline reads.

## Risks

* **No rate limiting.** Guests can call the heaviest reads (property search, map layer features, heatmap, area
  summary, comparables) without an account. Limit by IP at the proxy (Caddy, nginx, an ALB/WAF rule) before a public
  launch.
* **Bulk lookups have no list size limit** (`/api/property-school-analysis/bulk`, `/api/property-transportation-analysis/bulk`,
  `/api/predictions/bulk`). They read stored rows only, but a very long list is one large query.
