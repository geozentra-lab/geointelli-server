# Realtor service ZIPs (SCRUM-251)

A realtor chooses the ZIP codes they work in, so that later features can offer them for properties there. The unit is
the ZIP code. The service area is kept apart from the license:

| | License (`realtor_license_verifications`) | Service area (`realtor_service_zips`) |
|---|---|---|
| What it is | A verified legal fact | The realtor's business choice |
| Who decides | An admin reviews it (SCRUM-199/200) | The realtor alone; no review |
| How often it changes | Rarely | Often |

The license decides **which ZIPs may be chosen** and **whether a stored ZIP counts**.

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
holds no valid license are **skipped and reported** (the rest is saved). A ZIP that two requested counties share
(32008 lies in Lafayette and Gilchrist) is stored once.

### Answers

The whole request is checked before anything is written; a refused request leaves the old list as it was.

| Case | Status | Message (example) |
|---|---|---|
| Stored | 200 | the new list |
| A ZIP not of five digits, a county id 0 or negative, a `null`, a body that is not JSON | 400 | `zips[0]: each ZIP must be five digits` |
| The realtor holds no VERIFIED license with no expiration date or one not before today (UTC) | 409 | `A verified, unexpired realtor license is required before choosing service ZIPs` |
| A typed ZIP is not a Census ZIP area | 400 | `Invalid service area: 00000: not a Census ZIP area (PO-box-only ZIPs have none)` |
| A typed ZIP lies in a state without a valid license | 400 | `Invalid service area: 85003: in AZ, where you hold no verified, unexpired license` |
| A county is unknown | 400 | `Invalid service area: county 999999999: not found` |
| A county lies in a state without a valid license | 400 | `Invalid service area: county 20 (Maricopa): in AZ, where you hold ...` |
| A county has no FIPS code | 400 | `Invalid service area: county 30 (...): has no FIPS code, so its ZIPs are unknown` |
| More than 50 ZIPs after the counties were added | 400 | `At most 50 service ZIPs are allowed; this list has 81 after the counties were expanded` |

One 400 names **every** invalid ZIP and county, separated by `; `. The 50-ZIP check comes last, once the list is valid.
Miami-Dade alone has 81 ZIPs, so it can't be saved as a county; choose its ZIPs instead.

## When a stored ZIP counts (`active`)

A stored ZIP counts while **both** hold:

1. The realtor has a `VERIFIED` license **in the ZIP's state** with no expiration date or one not before today (UTC).
   A license in another state does not help: a realtor licensed in FL and AZ whose AZ license expired keeps the
   Florida ZIPs active and the Arizona ones not.
2. GeoZentra's latest realtor event in `role_grant_events`, if any, is not a revocation (the same rule as the active
   realtor of the directory, `UserRepository.ACTIVE_REALTOR`).

When a license expires or the realtor role is revoked, the rows are **not deleted**: they stop counting, and count again
after a renewal or a new grant. The rule is `JdbcRealtorServiceZipRepository.ACTIVE_SERVICE_ZIP`, an SQL condition on
`realtor_service_zips z` joined to `zcta_boundaries b`, for the features that will use the service areas (for example,
offering the realtors of a property's ZIP). A realtor whose Keycloak role was removed can't call the endpoints (403).

## ZIP data and its limits

- A ZIP is a **Census ZIP Code Tabulation Area** of `zcta_boundaries` (V62, SCRUM-209). It approximates a USPS ZIP as an
  area. **ZIPs used only for PO boxes, or for one building, have no area there, so they can't be chosen** (400 "not a
  Census ZIP area").
- `zcta_boundaries` holds **Florida and Arizona** today (local and RDS). A realtor licensed only in another state, for
  example Connecticut, can't choose any ZIP until that state's ZIP areas are loaded.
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
| Repository | `repository/JdbcRealtorServiceZipRepository.java` (JDBC; reads `zcta_boundaries`, `counties`, `states`, `realtor_license_verifications`, `role_grant_events`) |
| DTOs | `dto/RealtorServiceZipsRequest.java`, `RealtorServiceZipsDTO.java`, `RealtorServiceZipDTO.java`, `SkippedServiceZipDTO.java` |
| Security | `config/SecurityConfig.java`: `/api/realtors/me/**` realtor role only |

## Tests and manual check

- `RealtorServiceZipServiceImplTest`: the PUT rules with a mocked repository.
- `RealtorServiceZipControllerTest`: binding, 400 for bad bodies, 400 and 409 answers.
- `SecurityPolicyTest.serviceZipsAreForTheRealtorRoleOnly`: 401, realtor 200, every other role 403.
- `RealtorServiceZipDatabaseTest`, on PostgreSQL with the real V74 file: the county expansion against
  `zcta_boundaries.county_fips5s` (shared ZIP stored once, Georgia ZIP skipped), the Florida-only realtor refused an
  Arizona ZIP and county, 409, kept dates, the `active` flag after expiry, renewal, revocation and new grant, and the
  foreign keys. Opt-in: start a throwaway PostgreSQL on 127.0.0.1 with database and user `service_zips_test` and trust
  login, then run with `-Dservice.zips.test.url=jdbc:postgresql://127.0.0.1:<port>/service_zips_test`.
- Postman: `docs/postman/SCRUM-251-realtor-service-zips.postman_collection.json`. Folders 0-3 and 6 run as they are;
  folder 4 needs realtor_a's license for `home_state` expired first, folder 5 every license of realtor_b expired first
  (restore them afterwards).
