# Alert check progress, first check and too-broad searches (SCRUM-245)

QA on Dec 19, 2026: alert 7 (lender@, saved search 17) stayed `SCANNING` for more than 8 minutes with 80,000
matches and `baselineEstablished: false`. The response gave no total, did not say that a first check never
notifies, and nothing stopped a search that broad.

## How a check works (unchanged)

An alert on a saved search is checked in the background: every 30 seconds up to 10 batches of 500 matching
property IDs are read (`alerts.poll-delay-millis`, `alerts.steps-per-tick`, `alerts.id-batch-size`). The progress
of each alert is kept in its `alert_evaluation_states` row (cursor, count read, status), so a check resumes where it
stopped.

The first check of a search only records the properties it finds (the starting list, status `BASELINED`) and never
notifies. Later checks compare with that list and notify the new properties (status `COMPLETED`). A check that
starts after the search or the rule changed builds a new starting list and does not notify either.

## What changed

| | Before | After |
|---|---|---|
| Progress | `scannedMatches` only | `scannedMatches` of `totalMatches`, counted once when a check starts |
| First check | `baselineEstablished: false` | `firstRun: true` and a one-sentence `note` for the user |
| Too-broad search | scanned to the end, however large | refused at creation (400); a check of an existing alert is blocked (`SEARCH_TOO_BROAD`) |

### The limit

`alerts.max-matches` (env `ALERTS_MAX_MATCHES`), 10,000 by default, 1 to 100,000. It applies to `NEW_MATCH` and
`VALUATION_CHANGED` alerts on a saved search, the kinds that scan the search. A single-property alert is not
affected.

The count reads at most limit + 1 IDs with the same filters as the scan (`PropertySearchService.countMatchesUpTo`),
so a search of the whole state costs no more than one at the limit, about the price of 20 batches.

- **Creation** (`POST /api/alerts`): a search over the limit returns 400, with the message below, and nothing is
  saved. A search that cannot be read (invalid stored filters) is still created and blocked by the background check
  with its own reason, as before.
- **Each check**: before the first batch. Over the limit, nothing is scanned: status `BLOCKED`, `lastErrorCode`
  `SEARCH_TOO_BROAD`, `totalMatches` null. It is checked again at the alert's cadence (1 or 7 days), or at once when
  the search or the alert is edited or a check is requested (`POST /api/alerts/{id}/evaluate`).

Message (400 at creation, and `note` of a blocked alert):

> This search matches more than 10,000 properties, too many to monitor. Narrow it down (city, ZIP code, price,
> property type) so it can be monitored.

## API change (`GET /api/alerts/{id}/monitoring`)

Existing fields are unchanged. New fields:

| Field | Type | Meaning |
|---|---|---|
| `totalMatches` | number or null | properties matched when the current or last check started; null before a check, after the search or the alert is edited (until the next check counts it again) and when blocked as too broad |
| `firstRun` | boolean | true while the check only records the current properties and notifies nothing |
| `note` | string or null | short sentence for the user: the first-check note, or the too-broad reason |

Example, the QA case halfway:

```json
{
  "alertRuleId": 7,
  "status": "SCANNING",
  "baselineEstablished": false,
  "scannedMatches": 41500,
  "totalMatches": 80000,
  "firstRun": true,
  "note": "First check: saving the properties that match today. You will be notified of changes from the next check."
}
```

The frontend can show `scannedMatches / totalMatches`. The total is counted at the start, so properties added or
removed during a check can leave `scannedMatches` slightly above or below it: clamp the percentage to 100.

`note` is null for paused alerts and for other blocked reasons.

## Migration

`V75__add_alert_scan_total_matches.sql` adds the nullable column `alert_evaluation_states.total_matches`.
Flyway is disabled: apply it by hand before deploying (`ddl-auto: validate` fails without it). Rows that exist
already keep null until their next check starts.

## Tests

- `AlertRuleServiceImplTest`: refused over the limit for new-match and valuation alerts, nothing saved; accepted at
  exactly the limit; property alerts and unreadable searches not counted.
- `AlertEvaluationServiceImplTest`: total counted once per check; a search over the limit is blocked without any
  batch, with the next check at the daily or weekly cadence; exactly the limit is scanned; a search changed during a
  check is counted again when the check restarts, and blocked if it now goes over the limit.
- `ValuationAlertEvaluationServiceImplTest`: same block for valuation alerts on a saved search; a single property
  has a total of 1.
- `AlertMonitoringServiceImplTest`: the QA case (41,500 of 80,000, first run and note); later check of the same
  search; changed search; too-broad note; no note when paused or blocked for another reason; disabled monitoring.
- `AlertPropertyScanTest` (H2, real query): the capped count uses the scan filters and stops at the cap.
- `AlertRescheduleTotalMatchesTest` (H2): editing a saved search clears the total of every alert on it, and only
  on it. `AlertMonitoringRepositoryTest` (PostgreSQL, opt-in) checks the same for an edited alert.
