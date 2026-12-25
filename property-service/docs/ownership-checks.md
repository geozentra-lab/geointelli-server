# Ownership and organization checks (SCRUM-196)

Record-level access under the permission model of SCRUM-94: once a route lets a caller in (token and role, see
`config/SecurityConfig.java` and `docs/permission-matrix.md`), the service decides which records they reach. This page
lists those checks for every route that takes a record ID or returns a list of personal or organization data, and the
gap SCRUM-196 closed.

## Rules

* **The owner comes from the token.** Services read the caller with `CurrentUserService` (or the controller passes
  the token user as `actor`). No route outside `/api/admin/**` takes a user ID that decides whose data is read.
  An `organizationId` names a lender organization, never an owner: membership is checked on every request.
* **Someone else's record answers 404**, exactly like a missing one, so a caller cannot learn that it exists. The check
  runs before the body is validated and before anything is read further or changed.
* **Lists ask only for the caller's rows** (`findByUser_Id(caller, ...)`) or the organization's rows after the
  membership check.
* **Admin does not bypass ownership.** An admin reaches the investor, realtor and lender routes but sees only their
  own records there, and only the lender organizations they own or belong to.
* **A removed lender member loses access at the next request**: membership is read again on every request.

## Personal records (any signed-in account)

| Records | Routes | Check |
|---|---|---|
| Saved searches | `GET/PATCH/DELETE /api/saved-searches/{id}`, `GET /api/saved-searches/{id}/results`, `GET /api/saved-searches` | `findByIdAndUser_Id` / `findOwnedForUpdate(id, caller)`; list `findByUser_Id(caller)` |
| Alert rules | `GET/PATCH/DELETE /api/alerts/{id}`, `GET /api/alerts`, `GET /api/alerts/{id}/monitoring`, `POST /api/alerts/{id}/evaluate` | same; a new rule can only watch the caller's own saved search (`findOwnedForUpdate(savedSearchId, caller)`, else 404) |
| Favorites | `POST/DELETE /api/properties/{id}/favorite`, `GET /api/properties/favorites` | keyed by caller and property; the property is shared data |
| Contact requests | `GET /api/contact-requests/{id}` | only the requester and the chosen professional; anyone else 404 |
| Role requests | `GET /api/users/me/role-requests/{id}`, `POST /api/users/me/role-requests/{id}/cancel`, list | `findByIdAndUserId(id, caller)`; cancelling another user's request is 404 and changes nothing |
| Profile, preferences, entitlements, user dashboard, recommendations | `/api/users/me/**`, `/api/dashboards/user/**`, `/api/recommendations` | always the caller; no ID, except `countyId` of `/api/dashboards/user/target-market`: 404 unless it is in the caller's own preferences |
| Notifications (notification-service) | `GET /api/notifications`, `PATCH /api/notifications/{id}`, preferences | `findByIdAndRecipientKeycloakId(id, token subject)`; preferences keyed by the token subject |

## Investor records (role `investor` or `admin`)

| Records | Routes | Check |
|---|---|---|
| Portfolios | `GET/PATCH/DELETE /api/portfolios/{id}`, `GET /api/portfolios/{id}/summary`, `GET /api/portfolios` | `findByIdAndUser_Id` / `findOwnedForUpdate(id, caller)`; list `findByUser_Id(caller)` |
| Holdings | `/api/portfolios/{id}/holdings/**` | the portfolio first, then `findByIdAndPortfolio_Id(holdingId, portfolioId)`: a holding of another portfolio is 404 |
| Financial records | `/api/portfolios/{id}/holdings/{holdingId}/financial-records/**` | portfolio, then holding, then `findByIdAndHolding_Id(recordId, holdingId)` |
| Investor dashboard | `/api/dashboards/investor/**` | the caller's portfolios; an optional `portfolioId` not owned is 404 |
| Scenarios | `GET/PATCH/DELETE /api/scenarios/{id}`, `POST /api/scenarios/{id}/calculate`, `GET /api/scenarios`, `POST /api/scenarios` | `findByIdAndUser_Id(id, caller)`; list `findByUser_Id(caller)`; created for the caller |
| Investment calculation | `POST /api/calculations/investment` | computes from the body; reads and stores nothing |

## Realtor records (role `realtor` or `admin`)

| Records | Routes | Check |
|---|---|---|
| Clients, leads, tasks, transactions | `/api/clients/**`, `/api/leads/**`, `/api/tasks/**`, `/api/transactions/**` | `findByIdAndUser_Id` / `findOwnedForUpdate(id, caller)`; lists by caller |
| Links between them | creating a lead, task, transaction or activity | the linked client, lead or transaction must be the caller's (`CrmWorkReferenceServiceImpl`), else 404 |
| Activities, realtor dashboards | `/api/crm/activities`, `/api/*/{id}/activities`, `/api/dashboards/realtor/**` | the caller's rows only; `propertyId` of `/api/dashboards/realtor/market-context` is a 404 unless it is in the caller's own open deals or leads |

## Lender organizations (role `lender` or `admin`)

Every lender route takes an `organizationId`. `LenderOrganizationService.requireAccess` checks that the caller is its
owner or a member before anything else; an unknown organization and a foreign one are the same 404.

| Routes | Who | Check |
|---|---|---|
| `POST /api/lender/organizations` | any lender | created with the caller as owner |
| `GET /api/lender/organizations` | any lender | only the organizations the caller owns or belongs to |
| `GET /api/lender/organizations/{organizationId}/members` | owner and members | membership, else 404 before any account is read; lists userId, email, names and `owner` of everyone in the organization |
| `GET /api/lender/organizations/{organizationId}/members/lookup?email=` | owner | exact email only; 403 for a member, 404 for an outsider, before any account is read |
| `POST /api/lender/organizations/{organizationId}/members`, `DELETE .../members/{userId}` | owner | 403 for a member, 404 for an outsider; the owner cannot be removed (409); a new member must hold the `lender` (or `admin`) role in Keycloak, else 409 "This account is not a lender account." (503 when Keycloak cannot be asked; see `docs/onboarding-role-grants.md`) |
| `POST/GET /api/lender/applications`, `GET/PATCH /api/lender/applications/{id}`, `POST /api/lender/applications/import`, `GET /api/lender/pipeline` | owner and members | membership, then `findByIdAndOrganizationId(id, organizationId)`: an application of another organization is 404 |
| `GET /api/lender/applications/{id}/collateral-analysis` | owner and members | membership, then the application must be in that organization |
| `GET /api/dashboards/lender/application-pipeline`, `/approved-funded`, `/collateral-exposure` | owner and members | membership before any query; every query is filtered by that `organizationId` |
| `GET /api/dashboards/lender/mortgage-context` | any lender | computes from the query; reads no record |

The lender routes, the 6 scenario routes and the investment calculation are not in the SCRUM-194 matrix (188
endpoints); the sections above cover their record-level checks.

## Gap closed by SCRUM-196

`GET /api/lender/organizations/{organizationId}/members/search?q=` (added 2026-11-27, #276) let an organization owner
search **all** accounts of the platform by the first letters of an email or name, and returned their email, first
and last name. Any lender can create an organization and so become an owner: a lender could list the names and emails
of home buyers, realtors and investors who have nothing to do with lending, a few letters at a time.

SCRUM-196 removes that route. An owner finds a colleague by exact email (`/members/lookup`), which they already know
since the colleague must sign up first. The prefix search stays for admins (`GET /api/admin/users/search`).

After the removal, `GET .../members/search` only matches `DELETE .../members/{userId}`, so it answers 405 with no
account in the body. The 404 (unknown path) and 405 (wrong method) answers come from two handlers in
`GlobalExceptionHandler`, identical to the ones of SCRUM-194; before them both cases answered 500.

No other gap was found: every ID-based read or update and every list listed above already applied its check.

## Answers

| Case | Status |
|---|---|
| Own record, or organization the caller owns or belongs to | 200 / 201 / 204 |
| Another user's record, or an organization the caller does not belong to | 404 (same as missing) |
| Member who is not the owner, on an owner-only lender route | 403 |
| Invalid ID or input | 400 |
| No token / wrong role | 401 / 403 (route rules, before the service) |

## Verification

**Automated** (property-service):

* `UserOwnershipBoundaryTest`: user 7 against user 8's saved searches, alert rules (including an alert on another
  user's saved search), portfolios, holdings and financial records (including a holding of another portfolio),
  scenarios, contact requests and role requests: 404 with nothing changed; the lists ask only for user 7's rows.
* `LenderOwnershipBoundaryTest`: an outsider cannot read, list, create, update, analyze collateral, look up accounts
  or list members (404, nothing read); a member cannot manage members or look up accounts (403); a removed member gets
  404 at the next request.
* `LenderOrganizationServiceImplTest`: only an account with the lender (or admin) role in Keycloak is added (409
  otherwise, 503 when Keycloak cannot be asked, nothing stored); the members list gives email and names in one query.
* `CrmOwnershipBoundaryTest`: foreign clients, leads, tasks and transactions (SCRUM-94).
* `UserEmailLookupControllerTest`: `GET .../members/search` answers 405 with no account.

**Manual** (Postman): `docs/postman/SCRUM-196-ownership-checks.postman_collection.json`, two accounts A and B of each
role: A's record or organization is allowed for A and answers 404 to B, with success, invalid input and missing data
for each area.
