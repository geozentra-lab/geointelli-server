# Onboarding and Keycloak role grants (SCRUM-204)

At first login the user answers one onboarding page: home buyer, investor, lender or realtor. **The account type is the
user's professional realm role in Keycloak** (`investor`, `realtor` or `lender`), **one per account**. The legacy
`users.persona` column is no longer read or written; a user without a professional role is a home buyer.

```
first login ──> GET /api/users/me/entitlements: onboardingCompleted=false ──> onboarding page
                                          │
  Home buyer: POST /api/users/me/onboarding/complete      (no role; done)
  Investor / Lender: POST /api/users/me/role-requests     ──> admin approves (/api/admin/role-requests)
  Realtor: POST /api/users/me/realtor-license             ──> admin approves (/api/admin/realtor-license-verifications)
                                          │
        each choice sets onboardingCompleted; on approval GeoZentra grants the realm role in Keycloak
                                          │
              frontend refreshes the access token, then GET /api/users/me/entitlements
```

- **Home buyer**: nothing to grant; every signed-in account has the baseline features. The user can still choose a
  professional role later.
- **Investor** and **lender**: a role request (product decision of 2026-11-25: a GeoZentra admin assigns every
  role). It is answered `201` with status `PENDING` and listed in `pendingRoles`; the admin approves it
  (`/api/admin/role-requests`), which grants the role in Keycloak. `organizationName` is optional; the lender then
  creates or joins the organization (`/api/lender/organizations`). Listing a role in `onboarding.self-service-roles`
  grants it at once instead (`201` `APPROVED`, no admin), but only when the token's `email_verified` claim is `true`;
  without a verified e-mail the request stays `PENDING` for an admin (see [Self-service](#self-service)).
- **Realtor**: the license submission (SCRUM-199/200). The admin's approval grants the realtor role; until then
  `pendingRoles` contains `realtor`. Realtor is never self-service.
- **admin** is never granted or revoked by the application and is not an account type.

## One professional role per account

The user cannot change the account type: a request for another professional role is refused with `409` when the
account

- **holds** another one: in the token, unless GeoZentra revoked it after the token was issued; or granted by GeoZentra
  after the token was issued (so the rule holds before the token is refreshed);
- **waits** for another one: a pending investor or lender request (the user can cancel it), or a realtor license under
  review (for an investor or lender request).

This covers `POST /api/users/me/role-requests` and `POST /api/users/me/realtor-license`. To change an account type an
admin revokes the role (`POST /api/admin/users/{userId}/roles/{role}/revoke`); the user then chooses the other one.
Roles assigned by hand in the Keycloak console count as held; accounts that already had two roles keep them. The
admin sees such roles with `GET /api/admin/users/{userId}/roles` and can revoke them
([roles held now](#roles-held-now)).

## Database (V50)

Apply by hand in one transaction: `psql -v ON_ERROR_STOP=1 -1 -f V50__add_onboarding_role_grants.sql`.

| Object | Purpose |
|---|---|
| `users.onboarding_completed_at` | when the onboarding page was answered; NULL until then. Existing users with a persona other than USER, or with a realtor license submission, get the migration time |
| `role_requests` | investor and lender requests: `PENDING`, `APPROVED`, `REJECTED`, `CANCELLED`, `REVOKED`. At most one PENDING per user and role (partial unique index). `organization_name` is optional; a rejection needs `decision_reason`; every status except PENDING has `decided_at` |
| `role_grant_events` | append-only history of every grant and revocation done by GeoZentra: user, role, `GRANT`/`REVOKE`, source (`ROLE_REQUEST`, `SELF_SERVICE`, `REALTOR_LICENSE`, `ADMIN_REVOCATION`, `LICENSE_EXPIRY`), source record id, reason, deciding admin (null when automatic), time |

Roles assigned by hand in the Keycloak console have no event: the application never revokes them automatically. An
admin can revoke them; the revocation is then recorded.

## Keycloak setup

The application changes roles through the Keycloak Admin REST API with a **dedicated confidential client**, never a
person's login and never the Keycloak admin account:

1. Realm `geozentra` → Clients → Create: client id `geozentra-role-admin`, client authentication on, only "Service
   accounts roles" enabled (no standard or direct-access flow).
2. Service account roles → assign from client `realm-management`: `view-users`, `manage-users`, `view-realm`
   (`manage-users` also covers ending a user's sessions after a revocation).
3. Credentials → copy the client secret into the environment (below). The realm roles `investor`, `realtor` and
   `lender` must exist (SCRUM-94).

| Setting | Environment variable | Default |
|---|---|---|
| `keycloak.role-admin.enabled` | `KEYCLOAK_ROLE_ADMIN_ENABLED` | `false`: every grant or revocation answers 503 and nothing changes |
| `keycloak.role-admin.client-id` / `client-secret` | `KEYCLOAK_ROLE_ADMIN_CLIENT_ID` / `KEYCLOAK_ROLE_ADMIN_CLIENT_SECRET` | none |
| `keycloak.role-admin.server-url` / `realm` | `KEYCLOAK_ROLE_ADMIN_SERVER_URL` / `KEYCLOAK_ROLE_ADMIN_REALM` | taken from `KEYCLOAK_ISSUER_URI` (`http://host:port/realms/geozentra`) |
| `keycloak.role-admin.timeout-seconds` | `KEYCLOAK_ROLE_ADMIN_TIMEOUT_SECONDS` | 5 |
| `onboarding.self-service-roles` | `ONBOARDING_SELF_SERVICE_ROLES` | empty: every investor and lender request waits for an admin. `investor`, `lender` or `investor,lender` grants those at once to a verified e-mail; startup fails on realtor, admin or an unknown role. Empty, blank and comma-only values all mean no role; the startup log line `Onboarding self-service roles:` shows the effective list |
| `role-grants.realtor-license-expiry.enabled` / `cron` | `ROLE_GRANTS_REALTOR_EXPIRY_ENABLED` / `ROLE_GRANTS_REALTOR_EXPIRY_CRON` | `false` / `0 15 3 * * *` (UTC) |

The calls are the ones the official admin client wraps, made with Spring's RestClient (no Keycloak or RESTEasy
library): a client-credentials token (cached until 30 s before expiry, renewed once on 401),
`GET /admin/realms/{realm}/roles/{role}`, then `POST` or `DELETE /admin/realms/{realm}/users/{id}/role-mappings/realm`.
After every revocation `POST /admin/realms/{realm}/users/{id}/logout` (no body, 204) ends the user's sessions.
All these calls are idempotent. Secrets and tokens are never logged or returned.

## Consistency rules

- **Keycloak first, database second.** A decision calls Keycloak before writing anything. If Keycloak is off, refuses
  or cannot be reached, the answer is `503` and nothing changes: the request stays `PENDING`, the license stays
  `PENDING_REVIEW`. If the database write fails after Keycloak accepted, retrying the decision is safe (idempotent).
- **Self-service** (only for roles listed in `onboarding.self-service-roles`) **with Keycloak down** (or role
  management off): the request is kept `PENDING` (201) so an admin can approve it later.
- **Tokens**: a new or removed role reaches the user with their next access token. The frontend refreshes the token
  after a grant, then reads the entitlements again.
- **A revocation ends the user's sessions.** Once the role is removed in Keycloak and recorded, GeoZentra ends all of
  the user's Keycloak sessions (every device and client; Keycloak also refuses the refresh and offline tokens issued
  before). The user's next token refresh fails with `invalid_grant`, so the frontend has to send them to the sign-in
  page; the new token has no revoked role. This holds for the admin revocation and the realtor expiry run. Revoking a
  role the user does not hold is refused with `409` and ends no session (see [Roles held now](#roles-held-now)); an
  admin who revokes a role of their own account signs themselves out.
- **Access tokens already issued keep working until they expire.** This service checks them by signature and does not
  ask Keycloak, so the realm's access token lifespan bounds how long a revoked role keeps working (plus up to 60 s of
  clock skew in Spring's expiry check). It must be 5 minutes or less: Keycloak admin console, realm `geozentra` →
  Realm settings → Tokens → Access Token Lifespan, and no longer value in Clients → (the frontend's client) → Advanced
  → Advanced settings → Access Token Lifespan. The repository holds no realm export; `accessTokenLifespan=3600` in the
  local Keycloak commands of the dashboard card docs is only for a throwaway local realm.
- **Ending the sessions fails** (Keycloak unreachable or refusing, user deleted): the role is already removed and
  recorded, so the revocation is neither failed nor rolled back. The endpoint answers `200` with the recorded event as
  usual, the expiry run counts the user as revoked, and a warning is logged:
  `Role <role> of user <id> revoked, but their Keycloak sessions were not ended: <reason>` (no token or secret). The
  user keeps the session and loses the role when the current access token expires, since a refreshed token never
  carries a removed role. Revoking again does not retry the logout: the user no longer holds the role, so the route
  answers `409`. To end those sessions at once, sign the user out in the Keycloak admin console (the user's Sessions
  tab).
- **Realtor expiry**: the realtor role is held while the user has a VERIFIED license valid today (no expiration date,
  or expiring today or later, UTC). The daily run (or `POST /api/admin/role-grants/realtor-license-expiry`) revokes
  it otherwise; an expired verified license no longer blocks a new submission, so the renewed one can be sent.
  A rejected license never removes a role: a pending submission never granted one.

## Self-service

The product decision of 2026-11-25 is that an admin approves every investor and lender request, so
`onboarding.self-service-roles` is empty by default. A role listed there is granted at once only to a token whose
`email_verified` claim is the boolean `true` (Keycloak's default `email` client scope adds it). A missing claim,
`false` or a string counts as not verified: the request is saved `PENDING` with `decisionReason`
`"Waiting for an admin's approval: the e-mail address of this account is not verified"`, Keycloak is not called and
the request is listed in `GET /api/admin/role-requests` like any other. The admin's approval (with or without a
reason) or rejection replaces that text; a cancellation clears it. The request stays `PENDING` after the user
verifies the address: they can wait for the admin, or cancel and request again.

The variable is read twice, with the same result: through the placeholder `${ONBOARDING_SELF_SERVICE_ROLES:}` in
`application.yml`, and by Spring's relaxed binding of the environment (which also accepts
`ONBOARDING_SELFSERVICEROLES`). Set to empty (`ONBOARDING_SELF_SERVICE_ROLES=`), blank, or only commas, it binds to
no role. Do not quote it: with `docker run --env-file`, `""` is kept as two quote characters and the startup fails.

A grant made this way is recorded as `role_grant_events.source = 'SELF_SERVICE'` (`source_id` = the request,
`decided_by_user_id` null, reason `Granted on request: self-service role`), and the request is `APPROVED` with the
same `decision_reason` and no deciding admin.

## Realtor directory

`GET /api/contact-requests/professionals` and contact requests (`POST /api/contact-requests`) now use the realtor
role, not the persona: a user is listed and contactable while they have a VERIFIED license valid today and
GeoZentra has not revoked their realtor role since. A pending, rejected or expired license, or an admin revocation,
removes them.

### Licensed in the property's state (SCRUM-250)

A realtor may only represent clients in a state where they hold a license, and the license records that state
(`realtor_license_verifications.licensing_state`). The property's state comes from its county: `properties.county_id`,
then `counties.state_id`, then `states.code`.

`GET /api/contact-requests/professionals` takes an optional `propertyId`:

| Request | Answer |
|---|---|
| no `propertyId` | every active realtor, as before |
| `propertyId` of a property in a state | only the active realtors with a VERIFIED license valid today **in that state** |
| `propertyId` of a property without a county | **an empty page** (200): its state is unknown, so no realtor can be shown as licensed there |
| unknown `propertyId` | 404 `Property not found` |
| `propertyId` 0, negative or not a number | 400 |

Paging and the page fields (`content`, `page`, `size`, `totalElements`, `totalPages`) are unchanged. Since SCRUM-240
each row of `content` also carries license details (see below). With `propertyId`, SCRUM-252 ranks the realtors by
service area and performance and adds `match` (`ZIP`, `COUNTY` or `STATE`) to each item; see
[professionals-ranking.md](professionals-ranking.md). Without it, newest ID first with `match` null.

```
GET /api/contact-requests/professionals?propertyId=2&page=0&size=20
```

The state is checked **on the same license** as the other rules: one license must be VERIFIED, valid today and issued
for the property's state. An expired or rejected Florida license next to a valid Arizona one does not list the realtor
for a Florida property. A realtor licensed in two states appears for properties in both. The existing rules still
apply: a revoked realtor role removes the realtor everywhere.

`POST /api/contact-requests` refuses a request about a property when the chosen realtor holds no such license in the
property's state, or when the property has no county: 404 `Professional not found`, the same answer as for an
inactive realtor, so the check can't be used to find out where someone is licensed. It runs after the existing checks
(an unknown property still answers 404 `Property not found`); nothing is created.

The rule is `UserRepository.ACTIVE_REALTOR_IN_STATE` (`isActiveRealtorLicensedIn`; the list for a
property reads it in `JdbcProfessionalRankingRepository`, SCRUM-252).
The list reads the state with `PropertyRepository.findStateCode`; a contact request reads it in the query that already
checks the property and reads its address (`PropertyRepository.findContactAddress`, `stateCode`), so it adds no
property query. No migration. Tests: `ContactRequestServiceImplTest` (PostgreSQL, opt-in with
`-Dcontact.test.url=jdbc:postgresql://127.0.0.1:<port>/contacts_test`), `ContactRequestEventPayloadTest` and
`ContactAddressLookupTest`. Postman: folder 8 of `SCRUM-204-onboarding-role-grants.postman_collection.json`.

### Full names and license details (SCRUM-240)

A realtor is listed, and can be contacted, only with **a first and a last name** (spaces alone do not count). A
realtor with only a first name (for example "realtor") or no name at all no longer appears, and
`POST /api/contact-requests` refuses them with the same 404 `Professional not found` as an inactive realtor. The
placeholder name "Professional <id>" is gone. The rule is `UserRepository.FULL_NAME`, part of `ACTIVE_REALTOR` and
`ACTIVE_REALTOR_IN_STATE`, so the totals and pages count only listed realtors.

**API change** (the frontend has to follow it): each row of `content` now also carries the license that qualifies
the realtor.

| Field | Value |
|---|---|
| `id` | local user ID, sent back as `professionalUserId` |
| `name` | first and last name, trimmed |
| `brokerageName` | brokerage given with the license; `null` when none was given |
| `licenseStatus` | always `VERIFIED`: only realtors with a valid verified license are listed |
| `licensingState` | two-letter state of the license shown |
| `licenseExpirationDate` | `yyyy-MM-dd`; `null` when the license has none |
| `match` | `ZIP`, `COUNTY` or `STATE` with `propertyId` ([professionals-ranking.md](professionals-ranking.md)); `null` without |

Which license is shown when a realtor holds several valid verified licenses: with `propertyId`, the one of the
property's state; without, the one that lasts longest (no expiration date first, then the latest date, the newest
submission winning a tie). The licenses of a page are read in one query
(`RealtorLicenseVerificationRepository.findValidLicenses`).

```json
{ "content": [ { "id": 7, "name": "Realtor A", "brokerageName": "Sunshine Realty LLC", "licenseStatus": "VERIFIED",
                 "licensingState": "FL", "licenseExpirationDate": "2030-03-31", "match": null } ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1 }
```

Not covered: a name with two filled-in parts that is still made up (for example "dwqj joi") is listed; telling
real names from random letters needs a separate rule. No migration. Postman: folder 9 of
`SCRUM-204-onboarding-role-grants.postman_collection.json`.

## User endpoints (any signed-in account; 401 without a token)

### `GET /api/users/me/entitlements` (SCRUM-94, changed)

| Field | Meaning |
|---|---|
| `onboardingCompleted` | `false` until the onboarding page was answered: show the page while false |
| `onboardingCompletedAt` | when it was answered (the first answer is kept) |
| `roles` | realm roles of the token; the professional one is the account type |
| `pendingRoles` | roles waiting for a decision: pending role requests, plus `realtor` while the latest license is PENDING_REVIEW. Show "pending approval"; the features stay off until the role is in the token |

`persona` was removed from this response and from `GET /api/users/me`. `PATCH /api/users/me` only changes the names;
a `persona` field in the body is ignored.

### `POST /api/users/me/onboarding/complete`

The home buyer choice: marks the page as answered without a role and returns the entitlements (200). Calling it again
keeps the first time.

### `POST /api/users/me/role-requests`

```json
{ "role": "lender", "organizationName": "Acme Mortgage", "note": "NMLS 123456" }
```

Only `role` is required. 201 with `Location`:

```json
{ "id": 12, "role": "lender", "status": "PENDING", "organizationName": "Acme Mortgage", "note": "NMLS 123456",
  "decisionReason": null, "createdAt": "2026-11-25T10:00:00Z", "decidedAt": null }
```

The request answers the onboarding page and waits for an admin: show "pending approval" while `pendingRoles` contains
the role. Once approved (`GET /api/users/me/role-requests/{id}` shows `APPROVED`), refresh the access token: the new
role is only in the next token.

| Response | When |
|---|---|
| 201 | `PENDING` (the default); `APPROVED` at once when the role is listed in `onboarding.self-service-roles`, the token's `email_verified` is `true` and Keycloak accepted. A listed role without a verified e-mail is `PENDING` with `decisionReason` `"Waiting for an admin's approval: the e-mail address of this account is not verified"` |
| 400 | `role` missing or not investor/lender (`realtor` points to the license submission); field too long |
| 409 | the account already has the role (admin included), a request for that role is pending, or the account has or waits for another professional role |

### `POST /api/users/me/realtor-license` (SCRUM-199/200, changed)

Also answers the onboarding page, and is refused with `409` when the account has, or waits for, the investor or
lender role.

### `GET /api/users/me/role-requests`, `GET /api/users/me/role-requests/{id}`, `POST /api/users/me/role-requests/{id}/cancel`

The current user's requests, newest first; one of them (404 when missing or another user's); withdraw a pending one
(`CANCELLED`; 404, or 409 when already decided).

## Admin endpoints (realm role admin; 401 / 403)

| Endpoint | Effect | Errors |
|---|---|---|
| `GET /api/admin/role-requests?status=&role=&page=0&size=20` | review queue, newest first, with applicant id and e-mail; a `PENDING` item's `decisionReason` says when a self-service role was not granted because the e-mail is not verified | 400 bad page, size (1-100) or role |
| `GET /api/admin/role-requests/{id}` | one request | 404 |
| `POST /api/admin/role-requests/{id}/approve` body optional `{"reason": "..."}` | Keycloak grant, history row, request `APPROVED` with the admin | 404, 409 decided, 503 Keycloak (stays PENDING) |
| `POST /api/admin/role-requests/{id}/reject` `{"reason": "..."}` | request `REJECTED`; Keycloak not called | 400 no reason, 404, 409 decided |
| `POST /api/admin/realtor-license-verifications/{id}/approve` (existing) | now also grants `realtor` first | adds 503 Keycloak (stays PENDING_REVIEW) |
| `GET /api/admin/users?email=` | finds the account by exact email (case ignored): `id`, `keycloakUserId`, `username`, `email`, names, `realtorLicenseStatus`; the `id` goes into the user routes below. When old rows share the email (a Keycloak account deleted and signed up again), the newest one is returned | 400 missing or malformed email, 404 no account uses it |
| `GET /api/admin/users/search?q=&size=10` | suggestions while typing: accounts whose email, full name ("first last") or last name starts with `q`, case ignored, as `[{"id", "email", "firstName", "lastName"}]` by email (no email last), at most `size` (default 10, max 25), `[]` when none; newest row of each email only. See [Admin user search](#admin-user-search) | 400 `q` missing, under 2 or over 254 characters, `size` outside 1-25 |
| `GET /api/admin/users/{userId}/roles` | the investor, realtor and lender roles the user holds in Keycloak now, each with its source: the recorded grant, or `KEYCLOAK` for a role assigned in the Keycloak console. See [Roles held now](#roles-held-now) | 404 unknown user, 409 the user no longer exists in Keycloak, 503 Keycloak off, refusing or unreachable |
| `GET /api/admin/users/{userId}/role-grants` | grant history of a user, newest first (roles assigned in the Keycloak console have none) | 404 unknown user |
| `POST /api/admin/users/{userId}/roles/{role}/revoke` `{"reason": "..."}` | Keycloak revocation, history row, the user's approved request for that role `REVOKED`, then all of the user's Keycloak sessions ended (the user signs in again; a failure there is logged and still answers 200, see [Consistency rules](#consistency-rules)); the way to change an account type. Also for a role assigned in the Keycloak console | 400 role not investor/realtor/lender or no reason, 404, 409 the user does not hold the role (nothing changed, no session ended), 503 (nothing changed) |
| `POST /api/admin/role-grants/realtor-license-expiry` | runs the expiry check now: `{"checkedOn", "candidates", "revoked", "failed"}`; each revoked user's sessions are ended | failed revocations are retried by the next run |

All routes are under `/api/users/me/**` and `/api/admin/**`, so the SCRUM-94 route rules cover them unchanged.

### Who decided (SCRUM-239)

A role request in the admin routes carries `decidedByEmail` next to `decidedByUserId`, and a role grant
history row carries `decidedByEmail` next to its `decidedByUserId`: the account e-mail of that user, so the
admin pages can show who decided. It is null when `decidedByUserId` is null (a PENDING request, an automatic
grant, a license expiry revocation) or when that account has no e-mail. For a cancelled request it is the
applicant's own e-mail. For a `REVOKED` request `decidedByUserId` and `decidedByEmail` (and `decidedAt`) still
name the admin who approved it: a revocation does not change them. The admin who revoked the role is in the user's
role grant history (`GET /api/admin/users/{userId}/role-grants`, the `REVOKE` row with source `ADMIN_REVOCATION` and
its `decidedByEmail`). A held role carries `grantedByEmail` next to `grantedByUserId` in the same way
([Roles held now](#roles-held-now)). The fields were added; nothing was removed.

```json
{ "id": 50, "userId": 7, "applicantEmail": "jane@example.test", "role": "lender", "status": "APPROVED",
  "organizationName": "Acme Mortgage", "note": null, "decisionReason": "Checked NMLS",
  "decidedByUserId": 1, "decidedByEmail": "admin@example.test",
  "createdAt": "2026-11-25T10:00:00Z", "decidedAt": "2026-11-25T10:05:00Z" }
```

The e-mails are read without one query per row: a page of requests, a user's whole history and the roles a user
holds each read them in one query, and an approve, reject or revoke response uses the e-mail of the signed-in admin.

## Roles held now

The grant history only knows what GeoZentra did. A role assigned by hand in the Keycloak console has no grant record,
yet it counts as held ([one professional role per account](#one-professional-role-per-account)): the user is told to
ask an admin, so the admin screen reads the roles from Keycloak.

`GET /api/admin/users/{userId}/roles` (admin) reads the user's realm role mappings in Keycloak
(`GET /admin/realms/{realm}/users/{id}/role-mappings/realm`, which the role-management client may call with
`view-users`) and keeps the roles GeoZentra manages, ordered by name. `admin` and the realm's default roles
(`default-roles-*`, `offline_access`, `uma_authorization`) are left out; roles the user only gets through a group or a
composite role are not mapped directly and are not listed (the revoke route could not remove them either).

```json
[
  { "role": "investor", "source": "ROLE_REQUEST", "sourceId": 12, "reason": "NMLS checked",
    "grantedByUserId": 1, "grantedByEmail": "admin@example.test", "grantedAt": "2026-11-25T10:00:00Z" },
  { "role": "lender", "source": "KEYCLOAK", "sourceId": null, "reason": null,
    "grantedByUserId": null, "grantedByEmail": null, "grantedAt": null }
]
```

| Field | Meaning |
|---|---|
| `role` | `investor`, `realtor` or `lender` |
| `source` | `ROLE_REQUEST`, `SELF_SERVICE` or `REALTOR_LICENSE` when GeoZentra's latest record of the role is a grant; `KEYCLOAK` when there is none, or when the latest record is a revocation (the role was assigned again in the console) |
| `sourceId` | role request id (`ROLE_REQUEST`, `SELF_SERVICE`) or realtor license id (`REALTOR_LICENSE`) of that grant |
| `reason` | reason recorded with the grant |
| `grantedByUserId` | admin who approved the grant; null for self-service |
| `grantedByEmail` | account e-mail of that admin, read for all held roles in one query; null when `grantedByUserId` is null or the account has no e-mail |
| `grantedAt` | when GeoZentra granted the role |

The five grant fields are null for `KEYCLOAK`; the keys are always present. An empty array means no managed role. A
role GeoZentra granted but that was removed in the Keycloak console since is not listed (the history still ends with
the grant).

Every listed role can be revoked with `POST /api/admin/users/{userId}/roles/{role}/revoke`: a `KEYCLOAK` role is
removed in Keycloak and the revocation is recorded like any other (`REVOKE` / `ADMIN_REVOCATION`, reason, admin), so
the history then shows it. The revoke route checks that the user holds the role: GeoZentra's latest record of it is a
grant (Keycloak is then not asked first, as before), or Keycloak maps it to the user. Otherwise it answers `409` "The
user does not hold the ... role; nothing was changed" and records nothing; until now that case was recorded as a
revocation that changed nothing in Keycloak.

| Keycloak | Answer of the roles route | Answer of the revoke route |
|---|---|---|
| role management off or not configured | `503` "... not enabled ..." / "... not configured ..." | `503`, as before |
| unreachable, or timed out (`keycloak.role-admin.timeout-seconds`) | `503` "Keycloak could not be reached; the user's roles are unknown" | `503`, nothing changed |
| refuses (401/403) | `503` naming the missing `view-users` role | `503` |
| user deleted in Keycloak | `409` "The user no longer exists in Keycloak" | `409` |

As elsewhere, the message is safe to show and the technical cause is only logged (without tokens or secrets).

## Adding a lender organization member

The owner of an organization finds the colleague by exact email first, then adds them by id:

1. `GET /api/lender/organizations/{organizationId}/members/lookup?email=` (owner only): one account by exact email,
   case ignored, as `{"userId", "email", "firstName", "lastName", "member"}`, where `member` is true when the account
   is already the owner or a member. 400 missing or malformed email, 403 a member who is not the owner, 404 an
   outsider or no account uses the email.
2. `POST /api/lender/organizations/{organizationId}/members` `{"userId": ...}` (owner only, 204). The account must
   be able to use the lender routes, so it must hold the `lender` realm role (or `admin`) in Keycloak; until
   2026-12-20 any account was added, and an investor added this way got 403 on every lender route while the owner
   saw a success. The answers, in this order:

   | Case | Answer |
   |---|---|
   | invalid `organizationId`, outsider, member who is not the owner | 400 / 404 / 403, as before |
   | invalid `userId`, no account with this id | 400 / 404 "User not found" |
   | the owner, or an account that is already a member | 204, nothing changed, Keycloak not asked |
   | the account has no Keycloak id, no longer exists in Keycloak, or holds neither `lender` nor `admin` | `409` "This account is not a lender account." |
   | Keycloak cannot be asked (role management off or not configured, unreachable, timed out, refuses) | `503` "The account's lender role cannot be checked right now; nobody was added. Try again later." |
   | a lender (or admin) account | 204, added |

   Nothing is stored on a 409 or a 503. The 503 does not show the configuration detail of the admin routes
   ([Roles held now](#roles-held-now)); the server log has it. Keycloak is asked
   (`GET .../users/{id}/role-mappings/realm`, roles mapped to the user directly) before the organization is locked;
   the owner and the membership are checked again under the lock. A role the user only gets through a Keycloak
   group or composite role is not seen there, so such an account is refused; GeoZentra grants its roles directly.
   Members added before 2026-12-20 who are not lenders stay members until the owner removes them
   (`DELETE .../members/{userId}`).

Accounts are found only once their owner has signed in to GeoZentra at least once (the account row is created on the
first call). The routes are under `/api/lender/**` (lender or admin role); the owner check is in
`LenderOrganizationServiceImpl`, and the lookup does not lock the organization.

### Members list

`GET /api/lender/organizations/{organizationId}/members` (owner and members; 404 for anyone else) lists everyone of
the organization: the owner first (`owner: true`), then the members by user id (`owner: false`). Until 2026-12-20 it
returned the user ids only (`[7, 95]`); the frontend reads `userId` now.

```json
[
  {"userId": 7, "email": "owner@bank.example", "firstName": "Olga", "lastName": "Owner", "owner": true},
  {"userId": 95, "email": "colleague@bank.example", "firstName": "Cleo", "lastName": "Banks", "owner": false}
]
```

`email`, `firstName` and `lastName` are null when the account has none. The accounts are read in one query
(`findAllById`), whatever the size of the team; the Keycloak id is not returned.

From 2026-11-27 an owner could also search accounts by the first letters of an email or name
(`GET .../members/search`). Any lender who created an organization could then list other users' names and emails a
few letters at a time, so SCRUM-196 removed that route (`docs/ownership-checks.md`). Suggestions are for admins only
again ([admin user search](#admin-user-search)).

## Admin user search

`GET /api/admin/users/search?q=dan&size=10` (admin) feeds a type-ahead on the admin screens:

- `q` is trimmed, runs of spaces count as one, and case is ignored. `_`, `%` and `\` match themselves.
- It matches the start of the email (`dan` finds `dana@bank.example`), of the full name "first last" (`jane do`
  finds Jane Doe) or of the last name (`doe` finds Jane Doe). It does not match the middle of a word (`ane`).
- At least 2 characters. The frontend should wait for 2 characters and about 250 ms without typing before calling,
  and ignore answers to older requests.
- When several rows share an email, only the newest is listed, as in the lookup by email; an old row whose name
  matches while the newest row's does not is not listed.
- Picking a suggestion gives the `id` for the roles, role grant history and revoke routes;
  `GET /api/admin/users?email=` gives the full account with its realtor license status.

Migration `V53__add_user_search_columns.sql` adds three columns that Postgres computes on every insert and update,
`email_search` (`lower(email)`), `full_name_search` (lowercased "first last") and `last_name_search`, in collation
"C", each with an index. In code point order the values that start with a prefix are one range, so
`UserRepository.SEARCH` asks `prefix <= column < UserSearch.upperBound(prefix)` instead of `LIKE`. A range keeps using
the index when Postgres switches the prepared statement to a generic plan, which LIKE with a bound parameter does not.
The matches are sorted first, and the newest-row check runs only on the rows the limit takes.

Apply V53 by hand like the other migrations; it can run again safely. Adding stored columns rewrites `users` once
under a lock that also blocks reads (`users` is small). `UserSearchDatabaseTest` runs V53 and the query on a real
PostgreSQL when `ENVIRONMENTAL_TEST_DB_URL` points to a local `*_test` database, like the other database tests.

## Files

| Layer | Files |
|---|---|
| Migration | `db/migration/V50__add_onboarding_role_grants.sql` |
| Entities | `RoleRequest`, `RoleRequestStatus`, `RoleGrantEvent`, `RoleGrantAction`, `RoleGrantSource`; `User.onboardingCompletedAt` (`User.persona` kept, unused) |
| Repositories | `RoleRequestRepository`, `RoleGrantEventRepository`; `RealtorLicenseVerificationRepository.existsBlockingSubmission`; `UserRepository.findActiveRealtors` / `isActiveRealtor` (replace `findByPersona`), `isActiveRealtorLicensedIn` (the list query moved to `JdbcProfessionalRankingRepository` in SCRUM-252) and `PropertyRepository.findStateCode` / `findContactAddress` state code (SCRUM-250) |
| Services | `KeycloakRoleService(Impl)`, `RoleGrantService(Impl)`, `RoleRequestService(Impl)`, `OnboardingService(Impl)` (one role per account, onboarding state); changes in `RealtorLicenseReviewServiceImpl`, `RealtorLicenseVerificationServiceImpl`, `ContactRequestServiceImpl`, `UserProfileServiceImpl`, `UserEntitlementServiceImpl` |
| Controllers | `UserOnboardingController`, `UserRoleRequestController`, `AdminRoleRequestController`, `AdminRoleGrantController` |
| DTOs | `UserEntitlementsResponse` (onboarding fields, no persona), `UserDTO` and `UserProfileUpdateRequest` (no persona); `HeldRoleDTO` (roles held now) |
| Config | `KeycloakRoleAdminProperties`, `OnboardingProperties`, `RealtorLicenseExpiryScheduler`; `application.yml`, `.env.example` |
| Tests | `KeycloakRoleServiceImplTest` (mocked Keycloak), `OnboardingServiceImplTest`, `RoleRequestServiceImplTest`, `RoleRequestAdminApprovalTest` (request to admin queue through the real filter chain), `OnboardingPropertiesTest`, `RealtorLicenseVerificationServiceImplTest`, `RoleGrantServiceImplTest`, `RealtorLicenseReviewServiceImplTest`, `UserEntitlementServiceImplTest`, `ContactRequestServiceImplTest` (PostgreSQL), `SecurityPolicyTest`, `AdminRoleGrantControllerTest` |
| Postman | `docs/postman/SCRUM-204-onboarding-working-pipeline.postman_collection.json`: success path only, home buyer, investor, lender, realtor and an admin account change, with its own Keycloak logins (an admin and four fresh accounts per run); `docs/postman/SCRUM-204-onboarding-role-grants.postman_collection.json`: full checks with the error cases, one account |

## Verification log

### 2026-12-20: self-service needs a verified e-mail

- **Change:** a role listed in `onboarding.self-service-roles` is granted at once only when the token's
  `email_verified` claim is `true`; otherwise the request is `PENDING` with a `decisionReason` saying the e-mail is
  not verified, and appears in the admin queue. Cancelling a request clears that reason. The startup log shows the
  effective self-service list. No migration, no new field.
- **Unit:** `RoleRequestServiceImplTest` (unverified, missing and string claims stay PENDING with the reason and never
  call Keycloak; a role that is not self-service has no reason; the queue shows the reason and an approval replaces
  it; a cancellation clears it), `OnboardingPropertiesTest` (empty, blank and comma-only environment values bind to
  no role; a quoted or unknown value stops the startup), new `RoleRequestAdminApprovalTest` (real filter chain,
  controllers and service: with the setting blank an investor request is 201 PENDING and listed in
  `GET /api/admin/role-requests`; with it set, an unverified or missing claim is PENDING and queued, a verified one
  APPROVED). Full suite 2,582 tests, 0 failures, 0 errors, 149 skipped (the opt-in PostgreSQL tests, no test
  database configured).
- **Server:** the instant grants seen live came from `ONBOARDING_SELF_SERVICE_ROLES` being set in the server's
  environment; clearing it (`ONBOARDING_SELF_SERVICE_ROLES=`) and recreating the container restores admin approval.

### 2026-11-25

- **Automated:** full suite 1,746 tests, 0 failures. New: `KeycloakRoleServiceImplTest` (12, mocked Keycloak:
  token, role lookup, POST and DELETE mappings, token reuse and renewal on 401, disabled, missing secret, missing user
  409, missing role, 403, unreachable, wrong credentials), `RoleRequestServiceImplTest` (13),
  `RoleGrantServiceImplTest` (5), plus `RealtorLicenseReviewServiceImplTest` (grant before the decision, Keycloak
  failure keeps PENDING_REVIEW, rejection never calls Keycloak), `UserEntitlementServiceImplTest` and the new routes in
  `SecurityPolicyTest`.
- **Live, local scratch database with V50 and the real Keycloak token of an admin account, role management off:**
  38 of 38 checks. The application starts with `ddl-auto: validate`. `personaSelected` false for a new user, true
  with `personaSelectedAt` after `PATCH /api/users/me`. Role requests: admin 409 (already has the features), realtor
  400 pointing to the license, admin role 400, lender without organization 400, no token 401, another user's request
  404. Review queue with applicant e-mail and organization, filters and paging errors 400. Approval of a lender request
  and of a realtor license: 503 "not enabled ... nothing was changed", the request stays PENDING and the license
  PENDING_REVIEW, no history row. Rejection 200 with reason and admin, again 409. Revocation 503 / 400 / 404. Expiry
  run: the one user with a GeoZentra realtor grant and an expired license is the only candidate (failed while
  Keycloak is off). The test data and V50 were removed afterwards.
- **Live against the real Keycloak (`100.26.199.78:8090`, realm `geozentra`), role management on:** 35 of 35
  checks. Setup through the Keycloak admin API: the realm roles `investor`, `realtor` and `lender` (missing until
  then) and the client `geozentra-role-admin` (service account with view-users, manage-users, view-realm) were
  created and kept; a temporary test user was created and deleted at the end. The realm uses the e-mail as
  username. Results: persona alone grants nothing; lender request PENDING and listed in `pendingRoles`; admin
  approval maps `lender` in Keycloak, the old token keeps working without it, a new token has it, entitlements show
  `lender: true` and `/api/lender/organizations` answers 200; a second request and a second approval are 409.
  Admin revocation removes the mapping, the request becomes REVOKED and the lender route is 403 again. Realtor
  license approval maps `realtor` (CRM route 200) and blocks a new submission while valid; after setting the
  expiration to yesterday the expiry run revokes it (1 candidate, 1 revoked), the CRM route is 403, a second run
  finds nothing, and a new submission is accepted. History: lender GRANT/ROLE_REQUEST, lender
  REVOKE/ADMIN_REVOCATION, realtor GRANT/REALTOR_LICENSE, realtor REVOKE/LICENSE_EXPIRY. Investor request stays
  PENDING with self-service off and is cancelled; the tester's own roles are unchanged. The client secret used for
  the run existed only in memory: regenerate it in the Keycloak console (Credentials) before enabling the feature.

### 2026-11-25: self-service investor and lender, account type lock (superseded: roles only, below)

- **Automated:** full suite 1,760 tests, 0 failures. New `PersonaServiceImplTest` (7: persona to role, lender locked, grant newer than the token locks,
  pending realtor unlocked, USER never locked, revocation unlocks, admin change 400/404/200), `UserProfileServiceImplTest`
  (4: first selection, same persona keeps the time, a locked persona rejects the whole update, name-only update),
  `RoleRequestServiceImplTest` rewritten for self-service (lender without organization approved at once, investor,
  Keycloak down keeps PENDING, a role removed from the list waits, the list refuses realtor/admin/unknown),
  `UserEntitlementServiceImplTest` (`personaLocked`), and `PATCH /api/admin/users/{id}/persona` in `SecurityPolicyTest`.
- **Live against the real Keycloak, role management on, default `onboarding.self-service-roles`:** 37 of 37 checks.
  The existing `geozentra-role-admin` secret was read, not rotated. Lender request without organization: 201
  APPROVED with the self-service reason, `lender` mapped in Keycloak; with the old token entitlements already show
  `personaLocked: true` and nothing pending, and the new token gives `lender: true` and the lender route 200.
  Lock: BANK_LENDER → REALTOR 409 with the old token, → USER with a name 409 with the new token, name and persona
  unchanged, same persona 200 with the selection time kept. Investor request on the lender account: 201 APPROVED,
  persona stays BANK_LENDER. Admin persona change: ordinary account 403, no reason 400, unknown user 404, change 200
  with Keycloak roles unchanged, logged with the admin id and reason. Revoking investor and lender unlocks the
  persona. Realtor: the license waits (`pendingRoles: ["realtor"]`, not locked, CRM off), the choice can be corrected
  while pending, approval maps `realtor`, and the persona is locked at once (409). History: lender and investor
  GRANT/SELF_SERVICE, investor and lender REVOKE/ADMIN_REVOCATION, realtor GRANT/REALTOR_LICENSE. The tester's own
  roles are unchanged; the Keycloak test user, the test rows and V50 were removed from the scratch database.

### 2026-11-25: roles only (one professional realm role per account, persona removed; instant investor and lender superseded below)

- **Automated:** full suite 1,757 tests, 0 failures. `OnboardingServiceImplTest` (held roles: token, grant or revocation newer than the token, a token
  newer than a revocation; another held role, a pending request for another role and a pending license give 409; the
  first onboarding time is kept), `RoleRequestServiceImplTest` (one role per account through `create`, a revoked role
  frees the account, the request answers onboarding), `RealtorLicenseVerificationServiceImplTest` (a lender account
  gets 409 and nothing is saved; a submission answers onboarding), `UserProfileUpdateRequestTest` (`persona` from an
  older client ignored, other unknown fields still rejected), `UserEntitlementServiceImplTest`, `SecurityPolicyTest`
  (`/api/users/me/onboarding/complete`). `ContactRequestServiceImplTest` (15) run against a temporary PostgreSQL:
  only an active realtor is listed and contactable (revoked, expired or pending licenses and the legacy REALTOR
  persona are not), paging and counts of the native query.
- **Live against the real Keycloak, role management on:** 31 of 31 checks with two temporary test users (deleted
  afterwards); the existing client secret was read, not rotated. No persona fields in entitlements or the profile;
  `PATCH /api/users/me` with `persona` answers 200 and changes nothing. Lender request 201 APPROVED, `lender` mapped,
  onboarding answered. One role: investor request and realtor license 409 ("already a lender account") with the old
  and the new token; Keycloak keeps only `lender`. Admin revokes lender, the same stale token can then submit a
  realtor license (201); while it is pending an investor request is 409 ("realtor license is under review") and the
  user is not in the realtor directory. Approval maps only `realtor` and lists the user; a lender request is 409
  ("already a realtor account"); an admin revocation removes the user from the directory although the license is
  still valid. Home buyer: `POST /api/users/me/onboarding/complete` 200 with `roles: ["user"]`, the first time kept on
  a second call, and an investor request afterwards is 201 APPROVED. Anonymous onboarding 401. History: lender
  GRANT/SELF_SERVICE, lender REVOKE/ADMIN_REVOCATION, realtor GRANT/REALTOR_LICENSE, realtor REVOKE/ADMIN_REVOCATION.
  The tester's roles are unchanged; the test rows and V50 were removed from the scratch database.

### 2026-11-25: the admin approves every role (default)

- **Change:** `onboarding.self-service-roles` is empty by default (`application.yml`, `.env.example`,
  `OnboardingProperties`): investor and lender requests are `PENDING` until an admin approves them, like realtor
  licenses. Listing a role grants it at once, as before.
- **Unit:** `RoleRequestServiceImplTest` (18; new: by default every request is PENDING and Keycloak is not called; the
  self-service cases set the list), new `OnboardingPropertiesTest` (2: unset and empty bind to no self-service role, a
  list binds normalised). Full suite 1,760 tests, 0 failures.
- **Live against the real Keycloak, role management on, default settings:** five temporary accounts (deleted
  afterwards) and the tester as admin. Working-pipeline collection 46 requests, 107 checks; error-case collection 29
  requests, 50 checks; 0 failures. Investor and lender requests answer 201 `PENDING` and appear in `pendingRoles` and
  the admin queue; the admin's approval answers 200 `APPROVED` with the admin as decider and the next token carries
  the role; the history source is `ROLE_REQUEST`. Account change investor to lender: revoke, request, approval. The
  tester's roles are unchanged; the test rows and V50 were removed from the scratch database.

### 2026-12-20: a revocation ends the user's Keycloak sessions

- **Change:** `KeycloakRoleService.logoutUserSessions` calls `POST /admin/realms/{realm}/users/{id}/logout` with the
  role-management client's token; `RoleGrantServiceImpl.revoke` (admin revocation and realtor expiry run, the only
  paths that remove a role) calls it after the role is removed and recorded. A failed logout is logged and keeps the
  revocation (200, event recorded, expiry run counts it as revoked). No response shape changed and no migration.
- **Unit:** `KeycloakRoleServiceImplTest` (18; new: logout URL, method, bearer token of the revocation and empty body;
  401 renewal; 404 → 409; 403 → 503 naming manage-users without secret or token; unreachable and HTTP 500 → 503; no
  call without an id or with role management off), `RoleGrantServiceImplTest` (10; new: logout after the removal and
  the history row, a failed or unexpected logout error keeps the admin revocation and logs one warning, a failed
  removal ends no session, grants never log out, expiry run logs out only the revoked users and counts a failed logout
  as revoked). Full suite offline 2,577 tests, 0 failures, 0 errors, 149 skipped (the opt-in PostgreSQL tests).
- **Not checked live:** no Keycloak was called. The realm's access token lifespan is not in the repository; read it in
  the Keycloak admin console as described in [Consistency rules](#consistency-rules).

### 2026-12-20: roles assigned in the Keycloak console

- **Change:** `GET /api/admin/users/{userId}/roles` lists the investor, realtor and lender roles held in Keycloak now,
  with their source (the recorded grant, or `KEYCLOAK`); the revoke route also removes a `KEYCLOAK` role and records
  it, and answers `409` for a role the user does not hold (see [Roles held now](#roles-held-now)). No migration.
- **Automated:** full suite 2,585 tests, 0 failures, 0 errors, 149 skipped (the opt-in PostgreSQL tests without
  `ENVIRONMENTAL_TEST_DB_URL`). New: `KeycloakRoleServiceImplTest` (4: GET of the realm mappings with the token and
  every name returned, empty mappings; missing user 409 and 403 naming view-users; unreachable 503; blank Keycloak id
  400 and role management off 503 without a call), `RoleGrantServiceImplTest` (8: a recorded grant is revoked
  without a role lookup; a Keycloak-only role is revoked and recorded with reason and admin; a role assigned again
  after a revocation is revoked; a role not held is 409 and nothing is saved; Keycloak down during the check is 503;
  current roles with source `KEYCLOAK`, from a recorded grant, admin and default roles left out; unknown user 404),
  `AdminRoleGrantControllerTest` (6: JSON shape with null grant fields, empty array, 503 and 404 bodies, revoke 200
  and 409), and the route in `SecurityPolicyTest` (admin only).
- **Live:** not run. To check by hand: assign `lender` in the Keycloak console to an account without a grant record;
  `GET .../roles` shows `lender` / `KEYCLOAK`; the revoke answers 200 and the history shows `REVOKE` /
  `ADMIN_REVOCATION`; `GET .../roles` is then empty and a second revoke is 409.
- **With the session logout:** a `409` revoke ends no session, and a revoke whose logout failed cannot be repeated
  to retry it (the role is no longer held); end those sessions in the Keycloak admin console.
