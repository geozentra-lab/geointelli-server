# Realtor license verified notification (SCRUM-222)

When an admin approves a realtor license submission
(`POST /api/admin/realtor-license-verifications/{id}/approve`, see `realtor-license-review.md`), the applicant gets:

1. an in-app notification, in `GET /api/notifications` of the notification service, and
2. an email to their account email, sent at once.

Submissions (to the admins), rejections, and a realtor role removed when the license expires are covered by
`account-notifications.md`.

## How it works

```
approve (property-service, one transaction)
  ├─ Keycloak: grant the realtor role (SCRUM-204)
  ├─ realtor_license_verifications: status VERIFIED
  └─ realtor_license_notification_outbox: the event, as final JSON          (V67)
          │  after commit, every 5 s
          ▼
RabbitMQ  exchange geozentra.alerts, routing key accounts.v1 → queue geozentra.notifications.alerts
          ▼
notification-service (one transaction per event)
  ├─ consumed_alert_events: event ID claimed (a repeat is ignored)
  ├─ notifications: REALTOR_LICENSE_VERIFIED, always visible in the app       (V5)
  └─ notification_email_deliveries: cadence ACCOUNT, status QUEUED            (V5)
          │  email worker, every 30 s
          ▼
SES       to the account email
```

* **Only after the approval is saved.** The event is written in the approval transaction and published only after it
  commits. A failed approval (409 already decided, 409 expired, 503 Keycloak) writes no event.
* **One notification and one email per approval.** The outbox allows one event per submission, the event ID depends
  only on the submission, and the notification service ignores an event ID it already processed. A second approval of
  the same submission is a 409 and writes nothing.
* **Outages.** With RabbitMQ down, the approval still succeeds; the event waits in the outbox and is retried with a
  growing delay (30 s, doubling, at most 1 hour). After 10 failed attempts, about 3 hours, it is left as `FAILED`;
  setting it back to `PENDING` sends it again. With the email worker off or SES throttling, the email
  waits as QUEUED or RETRY (3 attempts by default). As for every other notification email, an uncertain SES outcome
  (timeout, 5xx) is marked UNKNOWN and not resent automatically, so nobody gets the same email twice.
* **Not an alert.** Email preferences do not apply: the email goes to the account email even when the user turned
  email notifications off or set no address there, and never waits for a daily or weekly digest. The in-app
  notification is shown even when in-app notifications are off. `REALTOR_LICENSE_VERIFIED` is not one of the
  `enabledEventTypes` users switch on and off.
* **No account email.** Only the in-app notification is created.

## Event contract: `REALTOR_LICENSE_VERIFIED` v1

Same envelope as the other events on `geozentra.alerts`. Published as persistent JSON with publisher confirms;
message ID = `eventId`, type = `REALTOR_LICENSE_VERIFIED`, app ID = `property-service`.

| Field | Value |
|---|---|
| `eventId` | `realtor-license-verified:{verificationId}`, the same on every retry |
| `source` | `property-service` |
| `eventVersion` | `1` |
| `eventType` | `REALTOR_LICENSE_VERIFIED` |
| `userId` | Keycloak ID of the applicant |
| `alertRuleId`, `savedSearchId`, `propertyId` | always `null` (the notification service rejects anything else) |
| `sourceChangeId` | `realtor-license:{verificationId}` |
| `occurredAt` | when the submission was approved |
| `payload.verificationId` | ID of the submission |
| `payload.licensingState` | two capital letters, for example `FL` |
| `payload.licenseNumber` | as submitted, at most 40 characters |
| `payload.decidedAt` | when the submission was approved, not after `occurredAt` |
| `payload.recipientEmail` | the account email (`users.email`), or `null` when the account has none |

The reviewing admin, the registry used and any review note are never sent.

```json
{
  "eventId": "realtor-license-verified:41",
  "source": "property-service",
  "eventVersion": 1,
  "eventType": "REALTOR_LICENSE_VERIFIED",
  "userId": "6f1c2d3e-0000-4000-8000-000000000041",
  "alertRuleId": null,
  "savedSearchId": null,
  "propertyId": null,
  "sourceChangeId": "realtor-license:41",
  "occurredAt": "2026-12-11T10:15:30.123456Z",
  "payload": {
    "verificationId": 41,
    "licensingState": "FL",
    "licenseNumber": "SL3456789",
    "decidedAt": "2026-12-11T10:15:30.123456Z",
    "recipientEmail": "jane@example.com"
  }
}
```

An event that breaks these rules goes to the dead-letter queue with one of `INVALID_LICENSE_TARGET`,
`INVALID_LICENSE_PAYLOAD` or `INCONSISTENT_LICENSE_PAYLOAD`.

## What the realtor sees

**In-app notification** (`GET /api/notifications`, mark read with `PATCH /api/notifications/{id}` `{"read": true}`):

* `eventType`: `REALTOR_LICENSE_VERIFIED`
* `title`: Your realtor license is verified
* `message`: Your FL realtor license SL3456789 was verified on 11 December 2026, 10:15 UTC. You can now use the
  GeoZentra realtor features.
* `payload`: the event payload above

**Email**, subject *Your GeoZentra realtor license is verified*:

```
Your realtor license is verified.

Licensing state: FL
License number: SL3456789
Verified on: 11 December 2026, 10:15 UTC

You can now use the GeoZentra realtor features, such as the realtor dashboard and your clients, leads, tasks and
transactions. If GeoZentra is open, sign out and sign in again to see them.
```

The HTML version uses the usual GeoZentra layout, labelled *YOUR ACCOUNT*, with an *Open GeoZentra* button to the
notifications page (`NOTIFICATIONS_EMAIL_INBOX_URL`). Its footer says the email was sent because of a change to the
GeoZentra account, and that account notices are sent even when email notifications are off.

The sign-out hint is there because the realtor role is in the access token: an open session sees the new features
only once it gets a new token.

## Settings

| Service | Variable | Default | Meaning |
|---|---|---|---|
| property-service | `REALTOR_LICENSE_PUBLISHER_ENABLED` | value of `CONTACT_REQUEST_PUBLISHER_ENABLED`, else `false` | publish the outbox to RabbitMQ |
| both | `ACCOUNT_NOTICE_ROUTING_KEY` | `accounts.v1` | routing key of the account notices; same value in both |
| property-service | `REALTOR_LICENSE_PUBLISH_POLL_DELAY_MILLIS` | 5000 | how often the outbox is read |
| property-service | `REALTOR_LICENSE_PUBLISH_BATCH_SIZE` | 20 | events published per poll at most |
| property-service | `REALTOR_LICENSE_PUBLISH_MAX_ATTEMPTS` | 10 | failed publications before an event is left `FAILED` |
| property-service | `REALTOR_LICENSE_PUBLISH_CONFIRM_TIMEOUT_SECONDS` | 10 | wait for the broker confirm |
| property-service | `REALTOR_LICENSE_PUBLISH_RETRY_BASE_SECONDS` | 30 | first retry delay, doubling up to 1 hour |
| notification-service | `NOTIFICATIONS_EMAIL_ENABLED`, `SES_FROM_ADDRESS` | existing | the email worker, as for all emails |

Emails reach real realtors only once SES production access is granted; until then SES accepts only verified
recipient addresses.

## Deployment

1. **notification-service first**: Flyway applies V5 on start, and the service binds `accounts.v1` to its queue. An
   older notification service would send these events to the dead-letter queue as `UNSUPPORTED_EVENT_TYPE`.
2. Apply **V67** to the property-service database by hand, as usual (V65 is the tax tables, V66 the listings).
3. Deploy property-service. Approvals made before step 2 would fail on the missing table, so do not approve in between.

## Code

| Service | Where |
|---|---|
| property-service | `RealtorLicenseReviewServiceImpl.decide` calls `RealtorLicenseNotificationService.recordVerified` after saving a VERIFIED decision; any future path that sets VERIFIED (automatic registry checks) must call it too |
| property-service | `RealtorLicenseNotificationServiceImpl` (writes the outbox row), `RealtorLicenseNotificationOutboxServiceImpl` + `RabbitRealtorLicenseEventPublisherImpl` (publishing), `RealtorLicenseNotificationDeliveryConfig` (schedule, RabbitMQ declarations), `RealtorLicenseNotificationProperties`, `dto/RealtorLicenseVerifiedEventDTO`, `V67__add_realtor_license_notification_outbox.sql` |
| notification-service | `AlertEventDecoderServiceImpl.decodeLicense`, `AlertEventConsumptionServiceImpl.consumeLicenseVerified`, `AccountNoticeEmailServiceImpl` (queues the email), `EmailDeliveryStateServiceImpl.prepareAccountNotice` (sends it before the alert emails), `SesEmailProviderServiceImpl` (account-notice wording), `dto/RealtorLicenseVerifiedPayloadDTO`, `V5__support_realtor_license_notices.sql` |

Alert and digest emails are unchanged: the preference-driven queries leave out the `ACCOUNT` deliveries, so a
preference change never cancels an account notice and an account notice never enters a digest.

## Manual verification

Postman: `docs/postman/SCRUM-222-realtor-license-notifications.postman_collection.json`. Set `baseUrl`
(property-service), `notificationsUrl` (notification-service), `admin_token` and `realtor_token` (a signed-in user
without a pending or verified submission), then run in order: submit, approve, the inbox shows one license
notification, mark it read, approve again (409), the inbox still shows one.

**Email.** Check the realtor's mailbox, or the delivery in the notification database:

```sql
SELECT cadence, status, recipient_email, attempts, last_error_code, accepted_at
FROM notification_email_deliveries WHERE cadence = 'ACCOUNT' ORDER BY id DESC LIMIT 5;
```

**RabbitMQ stopped.**

1. Stop RabbitMQ, then submit and approve a new license: the approval answers 200.
2. The event waits: `SELECT status, attempts, last_error_code FROM realtor_license_notification_outbox ORDER BY id DESC LIMIT 1;`
   shows `PENDING` with growing attempts and `BROKER_DELIVERY_FAILED`.
3. Start RabbitMQ. Within the retry delay the row becomes `SENT`, and the inbox shows exactly one notification.
