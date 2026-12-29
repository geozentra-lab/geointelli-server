# Realtor service ZIPs (SCRUM-251) and suggestions (SCRUM-253)

A realtor chooses the ZIP codes they work in, so that later features can offer them for properties there. The unit is
the ZIP code. The service area is kept apart from the license:

| | License (`realtor_license_verifications`) | Service area (`realtor_service_zips`) |
|---|---|---|
| What it is | A verified legal fact | The realtor's business choice |
| Who decides | An admin reviews it (SCRUM-199/200) | The realtor alone; no review |
| How often it changes | Rarely | Often |

The license decides **which ZIPs may be added** and **whether a stored ZIP counts**. A ZIP already stored is never
refused because of its license: it stays, and counts again once the license is valid.

## Endpoints

Realtor role only (`/api/realtors/me/**` in `SecurityConfig`): no token 401; a home buyer, investor, lender or admin
403. The owner is the bearer token, never a body field, so a realtor can't read or change another realtor's list.

### `GET /api/realtors/me/service-zips`

```json
{
  "zips": [
    { "zip": "32008", "stateCode": "FL", "counties": ["Dixie", "Gilchrist", "Lafayette", "Suwannee"],
      "active": true, "addedAt": "2026-12-23T09:31:18.710416Z" }
  ],
  "count": 1,
  "maxZips": 50,
  "skipped": []
}
```

| Field | Meaning |
|---|---|
| `zip` | Five-digit ZIP code, in ZIP order |
| `stateCode` | The ZIP's state: the state holding most of its area (`zcta_boundaries.state_code`) |
| `counties` | Names of the counties the ZIP lies in that GeoZentra knows (`counties.fips_code` in `county_fips5s`), by name |
| `active` | Whether the ZIP counts today (see below) |
| `addedAt` | When the ZIP was first added; replacing the list keeps it for ZIPs that stay |
| `skipped` | Always empty on GET |

An empty list when the realtor chose none.

### `PUT /api/realtors/me/service-zips`

The body is the **whole new list**: the old list is replaced in one transaction.

```json
{ "zips": ["32321"], "counties": [387, 420] }
```

| Field | Rules |
|---|---|
| `zips` | Optional. Five digits each, no `null`, at most 200 entries. Repeats are stored once |
| `counties` | Optional. County ids (`counties.id`), positive, no `null`, at most 50 entries. Each county adds every ZIP whose `zcta_boundaries.county_fips5s` contains the county's FIPS code (GIN index `idx_zcta_boundaries_counties`) |

`{}`, or both lists empty, clears the list. The answer has the same shape as GET, and `skipped` lists the county ZIPs
that were left out:

```json
"skipped": [ { "zip": "31631", "stateCode": "GA", "countyId": 423, "countyName": "Hamilton" } ]
```

**County ZIPs in another state.** A ZIP can lie in several counties, also across a state line: Census ZIP 31631 is a
Georgia ZIP that reaches into Hamilton County, Florida. When a county is saved, its ZIPs in a state where the realtor
holds no valid license are **skipped and reported** (the rest is saved), unless they are already stored. A ZIP that
two requested counties share (32008 lies in Lafayette and Gilchrist) is stored once.

**Stored ZIPs and the license.** Only what the request **adds** is checked against the licenses: a typed ZIP that is
not stored yet, and every county. A ZIP that is already stored can always be sent back, whatever the license of its
state, so the frontend can PUT the list it got from GET with changes: a ZIP whose license expired stays (`active:
false`) and counts again after the renewal. A realtor without any valid license can still keep, remove or clear
(`{}`) their stored ZIPs; only adding a ZIP or a county needs a valid license (409 otherwise).

Two PUTs of the same realtor run one after the other (the realtor's `users` row is locked for the transaction), so
overlapping requests can't mix their lists or store more than 50 ZIPs.

### Answers

The whole request is checked before anything is written; a refused request leaves the old list as it was.

| Case | Status | Message (example) |
|---|---|---|
| Stored | 200 | the new list |
| A ZIP not of five digits, a county id 0 or negative, a `null`, a body that is not JSON | 400 | `zips[0]: each ZIP must be five digits` |
| The request adds a ZIP or a county, and the realtor holds no VERIFIED license with no expiration date or one not before today (UTC) | 409 | `A verified, unexpired realtor license is required before choosing service ZIPs` |
| An added ZIP has no ZIP area (unknown, PO-box-only, or its state's ZIP areas are not loaded yet) | 400 | `Invalid service area: 00000: unknown ZIP, or its state's ZIP areas are not loaded yet` |
| An added ZIP lies in a state without a valid license | 400 | `Invalid service area: 85003: in AZ, where you hold no verified, unexpired license` |
| A county is unknown | 400 | `Invalid service area: county 999999999: not found` |
| A county lies in a state without a valid license | 400 | `Invalid service area: county 20 (Maricopa): in AZ, where you hold ...` |
| A county has no FIPS code | 400 | `Invalid service area: county 30 (...): has no FIPS code, so its ZIPs are unknown` |
| No ZIP area of a county is loaded (its state's ZIP areas are not loaded yet) | 400 | `Invalid service area: county 123 (Harris): no ZIP areas loaded for this county yet` |
| More than 50 ZIPs after the counties were added | 400 | `At most 50 service ZIPs are allowed; this list has 81 after the counties were expanded` |

One 400 names **every** invalid ZIP and county, separated by `; `. The 50-ZIP check comes last, once the list is valid.
Miami-Dade alone has 81 ZIPs, so it can't be saved as a county; choose its ZIPs instead.

## Suggestions (SCRUM-253)

### `GET /api/realtors/me/service-zips/suggestions`

A realtor who already uses GeoZentra should not start with an empty service area: this endpoint suggests ZIPs from
what GeoZentra already stores about them. It is **read only**: nothing is stored, the realtor adds the ZIPs they want
with `PUT /api/realtors/me/service-zips`. Same access as the other two endpoints (realtor role only, 401 / 403).

| Order | Source | Where the ZIP comes from |
|---|---|---|
| 1 | `DEAL` | the property of each of the realtor's deals (`crm_transactions`), newest deal first (`updated_at`); cancelled deals left out |
| 2 | `TARGET_COUNTY` | every ZIP area of each target county of the realtor's profile (`user_target_counties`), in the profile's order, then ZIP order, through `zcta_boundaries.county_fips5s` |
| 3 | `LEAD` | the property of each of the realtor's leads (`crm_leads`), newest lead first; lost leads and leads without a property left out. Leads come last because they arrive from lists that ignored location |

A property's ZIP is the first five digits of `addresses.zip` (a ZIP+4 such as `33131-1234` gives `33131`, spaces
around it are ignored). It must be a ZIP area of `zcta_boundaries`, which gives its state; a property without an
address, a ZIP or a ZIP area gives no suggestion.

Rules, applied in this order on the candidates above:

- only ZIPs of a state where the realtor holds a VERIFIED license with no expiration date or one not before today
  (UTC), like the PUT;
- ZIPs already in the realtor's list are left out (whether or not they count today);
- each ZIP once, with its first source: a deal ZIP that is also in a target county stays `DEAL`;
- at most 50 (`limit`), so a large target county can fill the list before the leads.

A realtor without a valid license, or without deals, target counties and leads, gets an empty list (200), not an error.
No migration: the endpoint reads existing tables only.

```json
{
  "suggestions": [
    { "zip": "33131", "stateCode": "FL", "counties": ["Miami-Dade"], "source": "DEAL",
      "sourceId": 42, "reason": "Deal: Brickell condo sale" },
    { "zip": "32052", "stateCode": "FL", "counties": ["Hamilton"], "source": "TARGET_COUNTY",
      "sourceId": 10, "reason": "Target county: Hamilton" },
    { "zip": "33139", "stateCode": "FL", "counties": ["Miami-Dade"], "source": "LEAD",
      "sourceId": 9, "reason": "Lead: Miami Beach buyer" }
  ],
  "count": 3,
  "limit": 50
}
```

`sourceId` is the id of the deal, county or lead, so the screen can link to it; `reason` is ready to show.

| Case | Status | Answer |
|---|---|---|
| Suggestions found | 200 | the list |
| No valid license, or no deals, target counties or leads with a usable ZIP | 200 | `suggestions: []`, `count: 0` |
| A deal in a state without a valid license | 200 | that ZIP is not in the list |
| No token / another role | 401 / 403 | |

How the screen uses it: show "My ZIPs" (GET) and "Suggested for you" (suggestions); when the realtor picks
suggestions and saves, send the whole new list (stored ZIPs plus the picked ones) with PUT; the picked ZIPs then
disappear from the suggestions.

## When a stored ZIP counts (`active`)

A stored ZIP counts while the realtor is an active realtor of the directory (`UserRepository.ACTIVE_REALTOR`), with the
license in the ZIP's state:

1. The realtor has a `VERIFIED` license **in the ZIP's state** with no expiration date or one not before today (UTC).
   A license in another state does not help: a realtor licensed in FL and AZ whose AZ license expired keeps the
   Florida ZIPs active and the Arizona ones not.
2. GeoZentra's latest realtor event in `role_grant_events`, if any, is not a revocation.
3. The account is linked to Keycloak (`users.keycloak_user_id` not blank).

When a license expires or the realtor role is revoked, the rows are **not deleted**: they stop counting, and count again
after a renewal or a new grant. Editing the list meanwhile keeps them as long as the PUT sends them back. The rule is `JdbcRealtorServiceZipRepository.ACTIVE_SERVICE_ZIP`, an SQL condition on
`realtor_service_zips z` joined to `zcta_boundaries b`, for the features that will use the service areas (for example,
offering the realtors of a property's ZIP). A realtor whose Keycloak role was removed can't call the endpoints (403).

## ZIP data and its limits

- A ZIP is a **Census ZIP Code Tabulation Area** of `zcta_boundaries` (V62, SCRUM-209). It approximates a USPS ZIP as an
  area. **ZIPs used only for PO boxes, or for one building, have no area there, so they can't be chosen** (400 "unknown
  ZIP, or its state's ZIP areas are not loaded yet").
- `zcta_boundaries` holds **Florida and Arizona** today (local and RDS), while a license can come from any state. A
  realtor licensed only in another state, for example Connecticut, can't choose any ZIP until that state's ZIP areas
  are loaded: a typed ZIP gets the same 400 as above, and a county of that state gets 400 "no ZIP areas loaded for
  this county yet".
- When a reload of `zcta_boundaries` removes an area the Census no longer publishes, the realtors' rows for it are
  removed with it (`ON DELETE CASCADE`). Reloads otherwise upsert on `zcta` and keep the rows.

## Database: V74

`V74__add_realtor_service_zips.sql` adds one table and one index and changes no existing table or row:

```
realtor_service_zips
  user_id    BIGINT       NOT NULL  -> users(id)
  zcta       CHAR(5)      NOT NULL  -> zcta_boundaries(zcta) ON DELETE CASCADE
  created_at TIMESTAMPTZ  NOT NULL  DEFAULT now
  PRIMARY KEY (user_id, zcta);  INDEX (zcta)
```

V71 is the search sort indexes; V72 and V73 are taken by open branches (listing observations, deal prices). The table
starts empty, so the migration is instant and needs no disk worth mentioning.

**Apply to RDS by hand**, in one transaction, after V62 (`zcta_boundaries`):

```
psql "<RDS connection>" -v ON_ERROR_STOP=1 -1 -f src/main/resources/db/migration/V74__add_realtor_service_zips.sql
```

## Files

| Layer | File |
|---|---|
| Migration | `db/migration/V74__add_realtor_service_zips.sql` |
| Controller | `controller/RealtorServiceZipController.java` |
| Service | `service/RealtorServiceZipService.java`, `service/impl/RealtorServiceZipServiceImpl.java` |
| Repository | `repository/JdbcRealtorServiceZipRepository.java` (JDBC; reads `zcta_boundaries`, `counties`, `states`, `realtor_license_verifications`, `role_grant_events`, `users`, and locks the realtor's `users` row during a PUT; the suggestions also read `crm_transactions`, `crm_leads`, `addresses` and `user_target_counties`) |
| DTOs | `dto/RealtorServiceZipsRequest.java`, `RealtorServiceZipsDTO.java`, `RealtorServiceZipDTO.java`, `SkippedServiceZipDTO.java`; suggestions: `ServiceZipSuggestionsDTO.java`, `ServiceZipSuggestionDTO.java`, `enums/ServiceZipSuggestionSource.java` |
| Security | `config/SecurityConfig.java`: `/api/realtors/me/**` realtor role only |

## Tests and manual check

- `RealtorServiceZipServiceImplTest`: the PUT rules and the suggestion rules (order, first source wins, unlicensed
  states and stored ZIPs left out, 50 at most, empty without a license or data) with a mocked repository.
- `RealtorServiceZipControllerTest`: binding, 400 for bad bodies, 400 and 409 answers, the suggestions answer.
- `SecurityPolicyTest.serviceZipsAreForTheRealtorRoleOnly`: 401, realtor 200, every other role 403, for GET, PUT and
  the suggestions.
- `RealtorServiceZipDatabaseTest`, on PostgreSQL with the real V74 file: the county expansion against
  `zcta_boundaries.county_fips5s` (shared ZIP stored once, Georgia ZIP skipped), the Florida-only realtor refused an
  Arizona ZIP and county, a county without ZIP areas, 409 for additions only, stored ZIPs kept, removed and cleared
  after the license expired, kept dates, the `active` flag after expiry, renewal, revocation, new grant and for an
  account without a Keycloak id, and the foreign keys. Suggestions (SCRUM-253): the Miami deal ZIP first then the
  target county's ZIPs, a deal in an unlicensed state not suggested, an empty list without data or a valid license,
  newest deal first then counties then leads with each ZIP once, cancelled deals, lost leads, leads without a property
  and stored ZIPs left out, ZIP+4 and unknown ZIPs, and the 50 limit. Opt-in: start a throwaway PostgreSQL on 127.0.0.1 with database
  and user `service_zips_test` and trust login, then run with
  `-Dservice.zips.test.url=jdbc:postgresql://127.0.0.1:<port>/service_zips_test`.
- Postman: `docs/postman/SCRUM-251-realtor-service-zips.postman_collection.json`. Folders 0-3 run as they are;
  folder 4 needs realtor_a's license for `home_state` expired first (the stored list can be sent back, adding a ZIP is
  409), folder 5 every license of realtor_b expired first (adding is 409, `{}` still clears); restore them afterwards.
  Folder 6 (suggestions) runs as it is; what realtor_a gets depends on their deals, target counties and leads (with
  none the list is empty and the two requests that use a suggestion are skipped). Folder 7 cleans up.
