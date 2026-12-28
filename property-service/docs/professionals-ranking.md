# Professionals list ranking (SCRUM-252)

`GET /api/contact-requests/professionals?propertyId=…` lists the realtors a user can contact about a property: only
those licensed in the property's state (SCRUM-250). This page explains their order: realtors who work near the
property and answer quickly come first.

Without `propertyId` nothing changes: every active realtor, newest ID first, with `"match": null`.

## Response

Each realtor now carries `match`, its group, so the frontend can label it:

```json
{
  "content": [
    { "id": 23, "name": "Ali Ben", "match": "ZIP" },
    { "id": 22, "name": "Sara Kay", "match": "COUNTY" },
    { "id": 8, "name": "Omar Diaz", "match": "STATE" }
  ],
  "page": 0, "size": 20, "totalElements": 3, "totalPages": 1
}
```

The response-rate share and the deal count are used for the order only; they are not returned.

## 1. Group, from the realtor's service ZIPs (SCRUM-251)

| `match` | The realtor… | Example: property in ZIP 32327, Wakulla County, FL |
|---|---|---|
| `ZIP` | has the property's ZIP among their service ZIPs | serves 32327 |
| `COUNTY` | has a service ZIP whose area reaches into the property's county | serves 32346 (also Wakulla) |
| `STATE` | is licensed in the state, with no service ZIP in that county (or none at all) | serves Miami ZIPs only |

- The property's ZIP is the first five digits of its address ZIP (`addresses.zip`, ZIP+4 accepted). It counts only
  when it is a known ZIP area (`zcta_boundaries`).
- A property whose ZIP is missing or unknown has no `ZIP` group: realtors fall back to `COUNTY`, then `STATE`.
- The county of a service ZIP comes from `zcta_boundaries.county_fips5s`; a ZIP can reach into several counties.
  A county without a FIPS code has no `COUNTY` group: every realtor is `STATE`.

## 2. Within a group: performance

1. **Answered share**, highest first: of the realtor's contact requests counted, the share answered within 24 hours.
   A realtor with no counted request has no share and comes **after** every realtor with one in the same group; they
   are never left out.
2. **Closed deals**, most first: CRM transactions (`crm_transactions`) in stage `CLOSED` with `closed_at` in the last
   12 months.
3. **User ID**, highest first, so the order is the same on every call and pages never overlap.

### How "answered" is measured

There is no "answered" field: it is read from the CRM data the contact request creates.

- Every contact request creates a lead in the realtor's CRM (`property_contact_requests.lead_id`).
- A request **counts** when it was submitted in the last **90 days** and at least **24 hours ago** (a request of two
  hours ago still has time to be answered, so it does not lower the share yet).
- It is **answered** when the realtor wrote one of these activities (`crm_activities`) on that lead within 24 hours of
  the submission:

| Activity | Meaning | Counts |
|---|---|---|
| `NOTE_ADDED` | a note on the lead | yes |
| `LEAD_STAGE_CHANGED` | the lead's stage changed, e.g. NEW to CONTACTED | yes |
| `LEAD_UPDATED` | the lead was edited | yes |
| `LEAD_CREATED` | written by the system when it creates the lead | **no** |

Example on December 28 at noon: requests of October 10 (answered in 3 hours), November 15 (never answered) and
December 27 at 8:00 (answered in 5 hours) count, 2 of 3 answered: 67%. A request of July 1 (over 90 days) and one of
this morning at 10:00 (under 24 hours) do not count.

## Paging and speed

One SQL query ranks and pages (`JdbcProfessionalRankingRepository`), with a second one for the total. Existing indexes
cover every lookup (`idx_property_contact_professional`, `idx_crm_activity_subject`, `idx_crm_transactions_owner`,
`idx_realtor_service_zips_zcta`, `idx_role_grant_events_user_role`); no migration. Measured on PostgreSQL 16 with 5,000
realtors licensed in the state, 15,000 service ZIPs and 50,000 contact requests: about 250 ms for the first page and
350 ms for the last.

## Tests

`ContactRequestServiceImplTest` (real PostgreSQL, opt-in with `-Dcontact.test.url=…`):

- `rankingListsZipThenCountyThenStateRealtors`
- `rankingFallsBackToTheCountyThenTheStateWithoutAKnownZip`
- `rankingOrdersAGroupByTheShareAnsweredWithin24Hours` (late answer, system activity, 90-day and 24-hour windows)
- `rankingBreaksTiesByClosedDealsOfTheLast12MonthsThenId`
- `rankingPagesAreStableAndDoNotOverlap`

`ContactRequestControllerTest.listsEachProfessionalsMatchForAProperty` checks the JSON field. Postman:
`src/main/resources/contracts/property-contact-requests.postman_collection.json`, request "List professionals ranked
for a property (SCRUM-252)".
