# Permission matrix (SCRUM-194)

Who may call each endpoint, and which records they may see once inside. It maps the 188 verified endpoints of
property-service and notification-service to the approved access levels, roles and ownership rules (parent scope
SCRUM-94). The rules live in `config/SecurityConfig.java` (property-service) and
`config/NotificationSecurityConfig.java` (notification-service); no endpoint uses method-level rules such as
`@PreAuthorize`, so these two files and the ownership checks below are the whole policy.

## 1. Summary

| Level | Who | Endpoints |
|---|---|---|
| GUEST | anyone, no token needed (a valid token works too) | 43 |
| LOGIN | any signed-in account, whatever its role | 42 |
| INVESTOR | realm role `investor` or `admin` | 22 |
| REALTOR | realm role `realtor` or `admin` | 29 |
| ADMIN | realm role `admin` | 52 |
| **Total** | | **188** |

Swagger UI (`/swagger-ui.html`, `/swagger-ui/**`), the API descriptions (`/v3/api-docs/**`) and the health checks
(`/actuator/health`, `/liveness`, `/readiness`) are public and are not counted.

A request is checked in three steps:

```
1. token     no token on a non-guest route ─────────────────────────────> 401
             invalid, expired or subject-less token on ANY route ───────> 401
2. role      signed in, but without the role the route needs ───────────> 403
3. owner     the record exists but belongs to someone else ─────────────> 404 (same answer as "does not exist")
```

## 2. Roles, personas and subscriptions

| Notion | Where it comes from | Grants access? |
|---|---|---|
| **Realm role** (`admin`, `investor`, `realtor`, `lender`) | the Keycloak access token (`realm_access.roles`), case-sensitive | **Yes.** It is the only thing the route rules read. Professional roles are granted by an admin after a role request or a realtor license review (SCRUM-204, `docs/onboarding-role-grants.md`) |
| **Persona** (account type picked at onboarding) | the onboarding answer | **No.** Choosing an account type only creates a pending request; the features stay off until the role is in the token. Client roles in Keycloak grant nothing either |
| **Subscription** | not implemented | **No.** `GET /api/users/me/entitlements` answers `subscriptionPolicy: NOT_CONFIGURED`: there is no billing-based grant or restriction |
| **Baseline user** | any valid token | Every signed-in account has the LOGIN features (section 5); there is no separate `user` role to assign |

Rules that apply everywhere:

* **Identity comes only from the token.** No GUEST, LOGIN, INVESTOR or REALTOR endpoint takes a user ID in its path,
  query or body; "my" data is always the token's user. Only ADMIN endpoints name another user (`{userId}`).
* **Admin does not bypass ownership.** An admin may call the INVESTOR and REALTOR routes, but sees and changes only
  their own portfolios, clients, leads, tasks and transactions there.
* **A record of someone else answers 404**, exactly like a missing one, so a caller cannot learn that it exists.
* **A token change takes effect with the next token.** A role granted or revoked reaches the user with their next
  access token (5 minutes at most); the frontend refreshes the token, then reads `GET /api/users/me/entitlements`.

## 3. Answers

| Case | Status | Body |
|---|---|---|
| Success | 200; 201 on most creations, 202 when an import or job is started, 204 on most deletions | the resource, the job, or nothing for 204 |
| No token on a non-guest route; bad token on any route | 401 | |
| Signed in without the needed role | 403 | |
| Route outside every rule | 401 for a guest, 403 when signed in (property-service denies anything not listed) | |
| Unknown path under a prefix the caller may use (for example `/api/users/me/unknown`) | 404 | |
| A method the path does not support (for example `PUT /api/saved-searches`) | 405, with the `Allow` header | |
| Invalid input (bad number, out-of-range value, missing required field) | 400 | the error format of `docs/error-responses.md` |
| Record not found, or not yours | 404 | |
| Conflict (duplicate request, property already a favorite, already decided, idempotency key reused with other input) | 409 | |
| Data missing for an existing record (no valuation, no score, no evidence for the area) | 200 | a `NO_DATA` / `UNAVAILABLE` status, an empty list or null fields with a note, depending on the endpoint's contract |

## 4. Endpoint matrix

Paths are written as in the controllers. "Owner" says which records the caller reaches.

### 4.1 GUEST: shared data, no owner (43)

None of these endpoints reads or creates the caller's account (SCRUM-212, `docs/guest-access.md`).

| Method | Path | Owner |
|---|---|---|
| GET | `/api/properties/search` | shared |
| GET | `/api/properties/{folio}` | shared |
| GET | `/api/properties/id/{id}` | shared |
| GET | `/api/properties/id/{id}/children` | shared |
| GET | `/api/properties/id/{id}/extra-features` | shared |
| GET | `/api/properties/id/{id}/valuation` | shared |
| GET | `/api/properties/id/{id}/valuations` | shared |
| GET | `/api/properties/id/{id}/forecast` | shared |
| GET | `/api/properties/id/{id}/price-divergence` | shared |
| GET | `/api/properties/id/{propertyId}/comparables` | shared |
| GET | `/api/properties/id/{propertyId}/comparables/candidates` | shared |
| GET | `/api/properties/id/{id}/location-intelligence` | shared |
| GET | `/api/properties/id/{id}/location-intelligence/schools` | shared |
| GET | `/api/properties/id/{id}/location-intelligence/transport` | shared |
| GET | `/api/properties/id/{id}/location-intelligence/risk` | shared |
| GET | `/api/properties/id/{id}/location-intelligence/crime` | shared |
| GET | `/api/properties/{propertyId}/favorite` | `false` for a guest; the caller's own flag when signed in |
| POST | `/api/properties/compare` | shared (2 to 5 property IDs in the body, nothing stored) |
| GET | `/api/images/property/{propertyId}` | shared |
| GET | `/api/predictions/bypropertyid` | shared |
| POST | `/api/predictions/bulk` | shared (IDs in the body, nothing stored) |
| POST | `/api/property-school-analysis/bulk` | shared (IDs in the body, nothing stored) |
| POST | `/api/property-transportation-analysis/bulk` | shared (IDs in the body, nothing stored) |
| GET | `/api/addresses/search` | shared |
| GET | `/api/addresses/suggest` | shared |
| GET | `/api/parcels` | shared |
| GET | `/api/parcels/byfolio` | shared |
| GET | `/api/locations/states` | shared |
| GET | `/api/locations/states/boundaries` | shared |
| GET | `/api/locations/counties` | shared |
| GET | `/api/locations/counties/boundaries` | shared |
| GET | `/api/locations/counties/crime-scores` | shared |
| GET | `/api/locations/counties/{countyId}/crime-score` | shared |
| GET | `/api/map/layers` | shared |
| GET | `/api/map/layers/{layerId}/features` | shared |
| GET | `/api/map/heatmap` | shared |
| GET | `/api/search/suggest` | shared |
| GET | `/api/market-evidence` | shared |
| GET | `/api/market-statistics/area-summary` | shared |
| GET | `/api/market-statistics/inventory-demand` | shared |
| GET | `/api/economic-indicators` | shared |
| GET | `/api/economic-indicators/{code}/observations` | shared |
| GET | `/api/rent-evidence` | shared |

### 4.2 LOGIN: any signed-in account (42)

#### Profile, onboarding and roles (14)

| Method | Path | Owner |
|---|---|---|
| GET | `/api/users/me` | the caller's account (created on first use) |
| PATCH | `/api/users/me` | the caller's account (names only) |
| GET | `/api/users/me/preferences` | the caller's preferences |
| PUT | `/api/users/me/preferences` | the caller's preferences |
| GET | `/api/users/me/entitlements` | the caller's roles, pending roles, features and organizations |
| POST | `/api/users/me/onboarding/complete` | the caller's account |
| POST | `/api/users/me/role-requests` | creates a request for the caller (409 if another professional role is held or pending) |
| GET | `/api/users/me/role-requests` | the caller's requests |
| GET | `/api/users/me/role-requests/{id}` | the caller's request; another user's → 404 |
| POST | `/api/users/me/role-requests/{id}/cancel` | the caller's pending request; another user's → 404 |
| POST | `/api/users/me/realtor-license` | the caller's license submission |
| GET | `/api/users/me/realtor-license` | the caller's latest submission |
| GET | `/api/users/me/realtor-license/history` | the caller's submissions |
| GET | `/api/recommendations` | built from the caller's preferences |

#### Favorites (3)

| Method | Path | Owner |
|---|---|---|
| GET | `/api/properties/favorites` | the caller's favorites |
| POST | `/api/properties/{propertyId}/favorite` | adds to the caller's favorites (404 for an unknown property) |
| DELETE | `/api/properties/{propertyId}/favorite` | removes from the caller's favorites |

#### Saved searches and alerts (13)

| Method | Path | Owner |
|---|---|---|
| POST | `/api/saved-searches` | created for the caller |
| GET | `/api/saved-searches` | the caller's searches |
| GET | `/api/saved-searches/{id}` | the caller's search; another user's → 404 |
| PATCH | `/api/saved-searches/{id}` | the caller's search; another user's → 404 |
| DELETE | `/api/saved-searches/{id}` | the caller's search; another user's → 404 |
| GET | `/api/saved-searches/{id}/results` | runs the caller's search; another user's → 404 |
| POST | `/api/alerts` | created for the caller |
| GET | `/api/alerts` | the caller's alert rules |
| GET | `/api/alerts/{id}` | the caller's rule; another user's → 404 |
| PATCH | `/api/alerts/{id}` | the caller's rule; another user's → 404 |
| DELETE | `/api/alerts/{id}` | the caller's rule; another user's → 404 |
| GET | `/api/alerts/{id}/monitoring` | the caller's rule; another user's → 404 |
| POST | `/api/alerts/{id}/evaluate` | the caller's rule; another user's → 404 |

#### Contact requests (3)

| Method | Path | Owner |
|---|---|---|
| POST | `/api/contact-requests` | sent by the caller to a listed realtor |
| GET | `/api/contact-requests/professionals` | shared list: realtors with a verified, unexpired license whose role was not revoked |
| GET | `/api/contact-requests/{id}` | visible to its **sender and its receiving realtor** only; anyone else → 404 |

#### User dashboard (4)

| Method | Path | Owner |
|---|---|---|
| GET | `/api/dashboards/user/favorites` | the caller's favorites |
| GET | `/api/dashboards/user/saved-searches` | the caller's saved searches |
| GET | `/api/dashboards/user/alerts` | the caller's alert rules |
| GET | `/api/dashboards/user/activity` | the caller's activity |

#### Other (1)

| Method | Path | Owner |
|---|---|---|
| GET | `/api/properties/external/{folio}` | shared (live call to the county property API, kept behind login because it is outbound) |

#### Notifications: notification-service (4)

| Method | Path | Owner |
|---|---|---|
| GET | `/api/notifications` | the caller's notifications (matched on the token subject) |
| PATCH | `/api/notifications/{id}` | the caller's notification; another user's → 404 |
| GET | `/api/notifications/preferences` | the caller's notification preferences |
| PUT | `/api/notifications/preferences` | the caller's notification preferences |

### 4.3 INVESTOR: role `investor` or `admin` (22)

Ownership is checked as a chain: the portfolio must belong to the caller, the holding must be in that portfolio, the
financial record must be in that holding. A break anywhere answers 404.

| Method | Path | Owner |
|---|---|---|
| POST | `/api/portfolios` | created for the caller |
| GET | `/api/portfolios` | the caller's portfolios |
| GET | `/api/portfolios/{id}` | the caller's portfolio; another user's → 404 |
| PATCH | `/api/portfolios/{id}` | the caller's portfolio; another user's → 404 |
| DELETE | `/api/portfolios/{id}` | the caller's portfolio; another user's → 404 |
| GET | `/api/portfolios/{id}/summary` | the caller's portfolio; another user's → 404 |
| POST | `/api/portfolios/{id}/holdings` | the caller's portfolio (404 for an unknown property) |
| GET | `/api/portfolios/{id}/holdings` | the caller's portfolio |
| GET | `/api/portfolios/{id}/holdings/{holdingId}` | holding of the caller's portfolio |
| PATCH | `/api/portfolios/{id}/holdings/{holdingId}` | holding of the caller's portfolio |
| DELETE | `/api/portfolios/{id}/holdings/{holdingId}` | holding of the caller's portfolio |
| POST | `/api/portfolios/{id}/holdings/{holdingId}/financial-records` | holding of the caller's portfolio |
| GET | `/api/portfolios/{id}/holdings/{holdingId}/financial-records` | holding of the caller's portfolio |
| GET | `/api/portfolios/{id}/holdings/{holdingId}/financial-records/{recordId}` | record of that holding |
| PATCH | `/api/portfolios/{id}/holdings/{holdingId}/financial-records/{recordId}` | record of that holding |
| DELETE | `/api/portfolios/{id}/holdings/{holdingId}/financial-records/{recordId}` | record of that holding |
| GET | `/api/dashboards/investor` | the caller's portfolios (an optional `portfolioId` not owned → 404) |
| GET | `/api/dashboards/investor/occupancy-exposure` | the caller's portfolios (same `portfolioId` rule) |
| GET | `/api/dashboards/investor/income-expenses-returns` | the caller's portfolios (same `portfolioId` rule) |
| GET | `/api/dashboards/investor/opportunities` | shared scores; "already held" marks the caller's portfolios (same `portfolioId` rule) |
| GET | `/api/opportunities` | shared scores |
| GET | `/api/properties/id/{id}/opportunity-score` | shared score |

### 4.4 REALTOR: role `realtor` or `admin` (29)

Every CRM record belongs to the realtor who created it. Links are checked too: a lead, task, transaction or activity
can only point to the caller's own client, lead or transaction (another realtor's → 404); a linked property must
exist (404).

| Method | Path | Owner |
|---|---|---|
| POST | `/api/clients` | created for the caller |
| GET | `/api/clients` | the caller's clients |
| GET | `/api/clients/{id}` | the caller's client; another realtor's → 404 |
| PATCH | `/api/clients/{id}` | the caller's client; another realtor's → 404 |
| DELETE | `/api/clients/{id}` | the caller's client; another realtor's → 404 |
| GET | `/api/clients/{id}/activities` | the caller's client |
| POST | `/api/clients/{id}/activities` | the caller's client |
| POST | `/api/leads` | created for the caller, on the caller's client |
| GET | `/api/leads` | the caller's leads |
| GET | `/api/leads/{id}` | the caller's lead; another realtor's → 404 |
| PATCH | `/api/leads/{id}` | the caller's lead; another realtor's → 404 |
| GET | `/api/leads/{id}/activities` | the caller's lead |
| POST | `/api/leads/{id}/activities` | the caller's lead |
| POST | `/api/tasks` | created for the caller; linked records must be the caller's |
| GET | `/api/tasks` | the caller's tasks |
| GET | `/api/tasks/summary` | the caller's tasks |
| GET | `/api/tasks/{id}` | the caller's task; another realtor's → 404 |
| PATCH | `/api/tasks/{id}` | the caller's task; another realtor's → 404 |
| DELETE | `/api/tasks/{id}` | the caller's task; another realtor's → 404 |
| GET | `/api/tasks/{id}/activities` | the caller's task |
| POST | `/api/transactions` | created for the caller; linked records must be the caller's |
| GET | `/api/transactions` | the caller's transactions |
| GET | `/api/transactions/pipeline` | the caller's transactions |
| GET | `/api/transactions/{id}` | the caller's transaction; another realtor's → 404 |
| PATCH | `/api/transactions/{id}` | the caller's transaction; another realtor's → 404 |
| GET | `/api/transactions/{id}/activities` | the caller's transaction |
| GET | `/api/crm/activities` | the caller's activities |
| GET | `/api/dashboards/realtor/clients-leads` | the caller's clients and leads |
| GET | `/api/dashboards/realtor/tasks-pipeline` | the caller's tasks and transactions |

### 4.5 ADMIN: role `admin` (52)

Operational routes; no owner. The user and role routes act on any account on purpose.

#### Users, roles and licenses (13)

| Method | Path | Note |
|---|---|---|
| GET | `/api/admin/users` | any account |
| GET | `/api/admin/users/search` | any account |
| GET | `/api/admin/users/{userId}/role-grants` | grant and revocation history of that user |
| POST | `/api/admin/users/{userId}/roles/{role}/revoke` | revokes a professional role in Keycloak (`admin` is never granted or revoked) |
| POST | `/api/admin/role-grants/realtor-license-expiry` | runs the realtor license expiry now |
| GET | `/api/admin/role-requests` | all requests |
| GET | `/api/admin/role-requests/{id}` | any request |
| POST | `/api/admin/role-requests/{id}/approve` | grants the role in Keycloak |
| POST | `/api/admin/role-requests/{id}/reject` | reason required |
| GET | `/api/admin/realtor-license-verifications` | all submissions |
| GET | `/api/admin/realtor-license-verifications/{id}` | any submission |
| POST | `/api/admin/realtor-license-verifications/{id}/approve` | grants the realtor role |
| POST | `/api/admin/realtor-license-verifications/{id}/reject` | |

#### Data quality, coverage, valuations and scores (9)

| Method | Path |
|---|---|
| GET | `/api/admin/data-quality/issues` |
| GET | `/api/admin/data-quality/issues/{reference}` |
| PATCH | `/api/admin/data-quality/issues/{reference}` |
| GET | `/api/admin/valuation-refresh-requests` |
| GET | `/api/admin/valuation-refresh-requests/{id}` |
| POST | `/api/admin/valuation-refresh-requests/{id}/cancel` |
| POST | `/api/admin/valuation-refresh-requests/{id}/retry` |
| GET | `/api/admin/coverage-health` |
| POST | `/api/admin/opportunity-scores/refresh` |

#### Imports and jobs (25)

| Method | Path |
|---|---|
| GET | `/api/admin/import-jobs` |
| GET | `/api/admin/import-jobs/{id}` |
| POST | `/api/admin/import-jobs/{id}/retry` |
| GET | `/api/admin/listing-sources` |
| GET | `/api/admin/listing-sources/{code}` |
| GET | `/api/admin/listing-sources/{code}/fields` |
| POST | `/api/admin/economic-indicators/import/bls-laus` |
| POST | `/api/admin/economic-indicators/import/census-population` |
| POST | `/api/admin/market-evidence/import` |
| POST | `/api/admin/market-evidence/recorded-sales/refresh` |
| POST | `/api/admin/rent-evidence/import` |
| POST | `/api/ingestion/import/folder` |
| POST | `/api/ingestion/import/owners` |
| POST | `/api/ingestion/import/{dataset}` |
| GET | `/api/ingestion/jobs/{id}` |
| POST | `/api/ingestion/run` |
| POST | `/api/ingestion/ingestbuildings` |
| POST | `/api/ingestion/ingest_extrafeatures` |
| POST | `/api/ingestion/ingest_sales` |
| POST | `/api/ingestion/ingestaddresses` |
| POST | `/api/images/import/csv` |
| POST | `/api/images/import/folder` |
| POST | `/api/images/import/zip/{zip}` |
| POST | `/api/properties/images/backfill` |
| GET | `/api/properties/images/backfill/jobs/{jobId}` |

#### Score calculations (5)

| Method | Path |
|---|---|
| POST | `/api/property-school-analysis/assign` |
| POST | `/api/property-school-analysis/calculate-all` |
| POST | `/api/property-school-analysis/{id}/calculate-property-score` |
| POST | `/api/property-transportation-analysis/calculate-all` |
| POST | `/api/property-transportation-analysis/{id}/calculate-property-score` |

## 5. Baseline features

Every persona (home buyer, investor, realtor and any other professional account) keeps all GUEST and LOGIN features:
search, property pages, maps, market data, favorites, saved searches, alerts, contact requests, recommendations, the
user dashboard, profile, onboarding, role requests and notifications. A professional role only **adds** routes;
none is removed when a role is granted, and revoking a role only removes that role's routes.

## 6. Risks and notes

| # | Point | Effect today | Suggestion |
|---|---|---|---|
| 1 | notification-service **allows** any route that is not `/api/notifications/**` (`anyRequest().permitAll()`), while property-service **denies** anything not listed | none: its only endpoints are the four notification routes | deny unknown routes there too, so a future endpoint is not public by mistake |
| 2 | The guest rule `GET /api/properties/*` is broad | none: the personal routes of the same shape (`/favorites`, `/external/*`) are matched first | keep personal routes above the guest rules when adding new ones |
| 3 | No rate limiting for guests | the heaviest reads (search, map features, heatmap, area summary, comparables) are open without an account | limit by IP at the proxy before a public launch (already noted in `docs/guest-access.md`) |
| 4 | Roles reach the user with the next token | a granted or revoked role takes up to 5 minutes | the frontend refreshes the token after a role change |

## 7. Verification

Manual checks with Postman: `docs/postman/SCRUM-194-permission-matrix.postman_collection.json`, one folder per level,
each with a success call, invalid input, missing data, the wrong-role and no-token answers, and the ownership checks
with two accounts of the same role. Folder 8 is generated from section 4 and checks the access of every
property-service endpoint: a guest route answers without a token; any other route answers 401 without a token and
403 to an account without the role (refused before the endpoint runs, so no job or import starts); every read route is
also called with the right role. Folder 6 covers the four notification-service endpoints.

| Coverage | Endpoints |
|---|---|
| Access checked (401 / 403 / reached) | 188 of 188 (184 in folder 8, 4 in folder 6) |
| Ownership checked with a second account (404 on the other account's record) | the personal, investor and realtor records: saved searches, alerts, portfolios, holdings, financial records, clients, leads, tasks, transactions, investor dashboard cards |

Local run on 2026-12-10 (folders 0 to 5, 7 and 8, property-service): 484 requests, 491 checks, all passed. Folder 6
needs a running notification-service and was not part of that run. The earlier contract `src/main/resources/contracts/permissions.postman_collection.json`
(SCRUM-94) stays valid.
