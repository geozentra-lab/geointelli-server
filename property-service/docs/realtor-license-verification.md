# Realtor license verification, applicant side — `/api/users/me/realtor-license`

Ticket SCRUM-200 (parent SCRUM-198 "Submit and manually verify real estate agent licenses", epic
SCRUM-39 "Realtor Workspace"). The admin side (list pending, approve, reject) is SCRUM-199, documented
in `realtor-license-review.md`; it builds on the same table.

A signed-in user who works as a real estate agent submits the details of their license. GeoZentra
checks the registry of the licensing state by hand (for example the Florida DBPR or New York DOS licensee
search) and records a decision. The user
can read their status at any time and, after a rejection, submit corrected details as a new record.

Since SCRUM-204 the submission is the realtor choice of the onboarding page: it marks the page as answered, and
an approved license grants the `realtor` realm role in Keycloak, which is the account type (the persona is no longer
used). An account has one professional role: a user who holds, or waits for, the investor or lender role gets 409
(docs/onboarding-role-grants.md).

## Data model

Table `realtor_license_verifications` (migration V37), one row per submission.

| Column group | Columns | Written by |
|--------------|---------|------------|
| Submission | `user_id`, `license_holder_name`, `licensing_state`, `license_number`, `license_expiration_date`, `brokerage_name`, `work_email`, `submitted_at` | this ticket, fixed at creation |
| Automatic check | `auto_check_result` (MATCH, NO_MATCH, INCONCLUSIVE), `auto_checked_at`, `auto_check_source`, `auto_check_note` | a future registry integration; informative only |
| Decision | `status` (PENDING_REVIEW, VERIFIED, REJECTED), `decision_method` (MANUAL, AUTOMATIC), `reviewed_by_user_id`, `decided_at`, `registry_source`, `rejection_reason` | SCRUM-199 (MANUAL) or a future automatic check (AUTOMATIC) |

Database rules:

- A pending row has no decision columns. A decided row has `decision_method`, `decided_at` and
  `registry_source`; a MANUAL decision also has the reviewer; an AUTOMATIC decision also has an
  automatic check result; a REJECTED row has a non-empty `rejection_reason`.
- A user has at most one PENDING_REVIEW row (partial unique index), so two concurrent submissions
  cannot both succeed.
- Rows are never deleted or edited by the applicant. A resubmission is a new row; the rejected row
  stays as history.

The three verification modes the table supports, chosen later by policy in the service that decides:
manual only (today), automatic only, or both (the automatic check records its finding, the row stays
pending, an admin decides with that finding in view).

## Endpoints

All three require a bearer token (Keycloak). The owner is always the user identified by the token;
no request names a user, and a user cannot read or create anyone else's submission. A request without
a token gets 401.

### `POST /api/users/me/realtor-license` — submit

Body:

| Field | Type | Rule |
|-------|------|------|
| `licenseHolderName` | string | required, 1 to 160 characters, trimmed |
| `licensingState` | string | required, two letters, upper-cased; any U.S. state, DC or territory code (56 codes, for example `FL`, `NY`, `PR`); an unknown code such as `ZZ` gives 400 (SCRUM-252) |
| `licenseNumber` | string | required, 1 to 40 characters, trimmed; only letters, digits, spaces, hyphens and periods, with at least one digit (SCRUM-252); the registry check decides whether the number exists |
| `licenseExpirationDate` | date `yyyy-MM-dd` | optional; from today (UTC) to 9999-12-31 |
| `brokerageName` | string | optional, max 160; blank becomes null |
| `workEmail` | string | optional, valid e-mail, max 254; an empty string becomes null, spaces only are an invalid e-mail |

Responses:

| Status | When |
|--------|------|
| 201 | created; body is the submission (see below), `Location: /api/users/me/realtor-license` |
| 400 | missing or invalid field, unknown state code, license number with a forbidden character or no digit, expiration date in the past or after 9999-12-31, unreadable JSON, a value the database cannot store (for example a NUL character) |
| 401 | no bearer token |
| 409 | the user already has a PENDING_REVIEW submission, or a VERIFIED one whose license has not expired (also when two submissions race) |

Example:

```json
{
  "licenseHolderName": "Jane Doe",
  "licensingState": "FL",
  "licenseNumber": "SL3456789",
  "licenseExpirationDate": "2027-03-31",
  "brokerageName": "Sunshine Realty LLC",
  "workEmail": "jane@sunshine-realty.example"
}
```

### `GET /api/users/me/realtor-license` — my latest submission

Returns the newest submission whatever its status. 404 when the user never submitted.

### `GET /api/users/me/realtor-license/history` — all my submissions

Newest first, including rejected ones. Empty array when the user never submitted.

### Submission response

```json
{
  "id": 12,
  "licenseHolderName": "Jane Doe",
  "licensingState": "FL",
  "licenseNumber": "SL3456789",
  "licenseExpirationDate": "2027-03-31",
  "brokerageName": "Sunshine Realty LLC",
  "workEmail": "jane@sunshine-realty.example",
  "status": "PENDING_REVIEW",
  "rejectionReason": null,
  "submittedAt": "2026-11-13T10:15:30.123456Z",
  "decidedAt": null
}
```

`rejectionReason` is filled only when `status` is `REJECTED`. The reviewer, the registry source and
the automatic check are never exposed to the applicant.

### Profile: `GET /api/users/me` and `PATCH /api/users/me`

The profile response gains `realtorLicenseStatus`: `PENDING_REVIEW`, `VERIFIED`, `REJECTED` or `null`
when the user never submitted. It is the status of the newest submission. The profile no longer has `persona`
(SCRUM-204).

## Status lifecycle

```
POST ──> PENDING_REVIEW ──(SCRUM-199 approve / automatic MATCH)──> VERIFIED
              │
              └──(SCRUM-199 reject with reason / automatic NO_MATCH)──> REJECTED ──(new POST)──> PENDING_REVIEW (new row)
```

An inconclusive check leaves the row PENDING_REVIEW. A VERIFIED row blocks new submissions while its
license is valid (no expiration date, or expiring today or later, UTC). Since SCRUM-204 an expired
verified license no longer blocks: the realtor submits the renewed license as a new row. Approval also
grants the Keycloak realm role `realtor`, and the daily expiry run revokes it once no verified license is
valid any more (`docs/onboarding-role-grants.md`).

## Files

| Layer | File |
|-------|------|
| Migration | `db/migration/V37__add_realtor_license_verifications.sql` |
| Entity | `entity/RealtorLicenseVerification`, enums `RealtorLicenseVerificationStatus`, `RealtorLicenseDecisionMethod`, `RealtorLicenseAutoCheckResult` |
| Repository | `repository/RealtorLicenseVerificationRepository` (owner queries plus a by-status page for SCRUM-199) |
| DTOs | `dto/RealtorLicenseSubmissionRequest`, `dto/RealtorLicenseVerificationDTO`; `dto/UserDTO.realtorLicenseStatus` |
| Service | `service/RealtorLicenseVerificationService`, `service/impl/RealtorLicenseVerificationServiceImpl` |
| Controller | `controller/RealtorLicenseVerificationController`; `controller/UserController` fills the profile field |
| Errors | `exception/RealtorLicenseNotFoundException` (404), `advice/RealtorLicenseExceptionHandler` (race → 409) |

## Manual verification (Postman)

Collection `docs/postman/SCRUM-200-realtor-license.postman_collection.json`. Variables: `baseUrl`,
`access_token` (user A), `access_token_b` (a second user, for ownership). The collection does not
need the SCRUM-199 endpoints: the "after rejection" case is prepared with one SQL statement, shown in
the request description, that rejects user A's pending row the way the admin endpoint will.

| # | Request | Expect |
|---|---------|--------|
| 01 | GET latest before any submission | 404 |
| 02 | GET history before any submission | 200, `[]` |
| 03 | POST valid submission | 201, status PENDING_REVIEW, trimmed values, `decidedAt` null |
| 04 | GET latest | 200, same id as 03 |
| 05 | GET /api/users/me | 200, `realtorLicenseStatus` = PENDING_REVIEW, no `persona` (SCRUM-204) |
| 06 | POST again while pending | 409 |
| 07 | POST missing required fields | 400, message names the fields |
| 08 | POST state `ZZ` | 400, message names `ZZ` |
| 08b | POST license number `abc` (no digit) | 400, message explains the number rule |
| 08c | POST license number `SL#123` (forbidden sign) | 400, message explains the number rule |
| 09 | POST expiration date in the past | 400 |
| 10 | POST invalid e-mail | 400 |
| 11 | POST without token | 401 |
| 12 | GET latest as user B | 404 (B does not see A's submission) |
| 13 | GET history as user B | 200, `[]` |
| 14 | (after the SQL rejection) GET latest | 200, status REJECTED, `rejectionReason` filled |
| 15 | POST corrected submission after rejection, as a New York license (`ny`, ` 10401234567 `) | 201, new id, PENDING_REVIEW, saved as `NY` / `10401234567` |
| 16 | GET history | 200, two rows, newest first, the old one still REJECTED |
