# Account notifications: realtor license and role events

Four account events create notifications. They take the same outbox → RabbitMQ → notification-service path as the
verified-license notice (`realtor-license-notifications.md`).

| Event type | When | Who is told | In app | Email |
|---|---|---|---|---|
| `REALTOR_LICENSE_SUBMITTED` | a user submits a realtor license (`POST /api/users/me/realtor-license`) | every admin | yes | no |
| `REALTOR_LICENSE_REJECTED` | an admin rejects it (`POST /api/admin/realtor-license-verifications/{id}/reject`) | the applicant | yes | yes, at once |
| `ROLE_REVOKED` | an admin removes a role (`POST /api/admin/users/{userId}/roles/{role}/revoke`), or the daily license-expiry run removes `realtor` | the user | yes | yes, at once |
| `ROLE_REQUEST_PENDING` | a role request is left waiting for an admin (`POST /api/users/me/role-requests` answers `PENDING`) | every admin | yes | no |

An approved license still sends `REALTOR_LICENSE_VERIFIED`, unchanged.

Every notification carries `payload.link`, the page of the web app the notification should open:

| Event type | `payload.link` |
|---|---|
| `REALTOR_LICENSE_SUBMITTED` | `{"path": "/admin/realtor-licenses", "query": {"status": "PENDING_REVIEW"}}` |
| `REALTOR_LICENSE_REJECTED` | `{"path": "/settings", "query": {}}` |
| `ROLE_REVOKED` | `{"path": "/settings", "query": {}}` |
| `ROLE_REQUEST_PENDING` | `{"path": "/admin/role-requests", "query": {"status": "PENDING", "role": "lender"}}` (the requested role) |

## How it works

```
the change (property-service, one transaction)
  ├─ the license submission, rejection, role history record or role request is saved
  └─ account_notification_outbox: the event, as final JSON                    (V78)
          │  after commit, every 5 s
          ▼
  admin notices: Keycloak lists the users with the admin realm role, one copy is published per admin
          ▼
RabbitMQ  exchange geozentra.alerts, routing key accounts.v1 → queue geozentra.notifications.alerts
          ▼
notification-service (one transaction per event)
  ├─ consumed_alert_events: event ID claimed (a repeat is ignored)
  ├─ notifications: always visible in the app                                (V6)
  └─ notification_email_deliveries: cadence ACCOUNT, only for a rejection or a removed role
```

* **Only after the change is saved.** The outbox row is written in the transaction of the change and published only
  after it commits. A refused submission, a 409 decision or a failed revocation writes nothing.
* **One notification per person per event.** The outbox allows one row per event ID. Event IDs depend only on what
  happened (`realtor-license-submitted:{verificationId}`, `realtor-license-rejected:{verificationId}`,
  `role-revoked:{roleGrantEventId}`, `role-request-pending:{roleRequestId}`), and the notification service ignores an
  event ID it already processed.
* **Admins are found when the event is published, not when it is written.** The outbox row for an admin notice holds
  no recipient. The publisher asks Keycloak for the users with the `admin` realm role
  (`GET /admin/realms/{realm}/roles/admin/users`, 100 at a time, at most 1000), skips disabled users, and publishes one
  copy per admin with `userId` set to that admin and event ID `{event ID}:{admin Keycloak ID}`. Only direct mappings
  of the `admin` role count, not roles given through a group or a composite role. The role-management service account
  already has the `view-users` and `view-realm` permissions this needs.
* **Outages.** As for the verified-license notice: the change still succeeds, and the row is retried after 30 s,
  doubling up to 1 hour, and left `FAILED` after 10 attempts. `last_error_code` says why:

  | Code | Meaning |
  |---|---|
  | `BROKER_DELIVERY_FAILED` | RabbitMQ refused or did not confirm. For an admin notice, copies already confirmed are published again on the retry and the notification service ignores them. |
  | `ADMIN_LOOKUP_FAILED` | Keycloak could not list the admins (down, or the service account lost a permission) |
  | `NO_ADMINS` | the row is `SENT`, but nobody has the admin role, so nobody was told |

* **Not an alert.** Email preferences and in-app preferences do not apply, as for the verified-license notice. The
  rejection and role-removed emails go to the account email at once and never wait for a digest. Admin notices are
  in-app only.
* **No account email.** Only the in-app notification is created.
* **Every role removal is announced**, including the realtor role taken away by the daily license-expiry run
  (`source` `LICENSE_EXPIRY`). The removal is told before the user's sessions are ended.
* **Self-service roles.** A role request granted at once (`onboarding.self-service-roles`) is not waiting, so it tells
  no admin. With the default empty list, every investor and lender request tells the admins.

## Event contracts, version 1

Same envelope as `REALTOR_LICENSE_VERIFIED`. Published as persistent JSON with publisher confirms; message ID =
`eventId`, type = `eventType`, app ID = `property-service`. `alertRuleId`, `savedSearchId` and `propertyId` are always
`null`.

| Event type | `eventId` | `userId` | `sourceChangeId` | `occurredAt` |
|---|---|---|---|---|
| `REALTOR_LICENSE_SUBMITTED` | `realtor-license-submitted:{verificationId}:{adminKeycloakId}` | the admin | `realtor-license:{verificationId}` | when it was submitted |
| `REALTOR_LICENSE_REJECTED` | `realtor-license-rejected:{verificationId}` | the applicant | `realtor-license:{verificationId}` | when it was rejected |
| `ROLE_REVOKED` | `role-revoked:{roleGrantEventId}` | the user | `role-grant-event:{roleGrantEventId}` | when the role was removed |
| `ROLE_REQUEST_PENDING` | `role-request-pending:{roleRequestId}:{adminKeycloakId}` | the admin | `role-request:{roleRequestId}` | when it was requested |

Payloads:

| Event type | Payload fields |
|---|---|
| `REALTOR_LICENSE_SUBMITTED` | `verificationId`, `applicantEmail` (or `null`), `licenseHolderName`, `licensingState`, `licenseNumber`, `submittedAt`, `link` |
| `REALTOR_LICENSE_REJECTED` | `verificationId`, `licensingState`, `licenseNumber`, `decidedAt`, `rejectionReason`, `recipientEmail` (or `null`), `link` |
| `ROLE_REVOKED` | `roleGrantEventId`, `role` (`investor`, `realtor` or `lender`), `reason`, `source` (`ADMIN_REVOCATION` or `LICENSE_EXPIRY`), `revokedAt`, `recipientEmail` (or `null`), `link` |
| `ROLE_REQUEST_PENDING` | `roleRequestId`, `applicantEmail` (or `null`), `role` (`investor` or `lender`), `organizationName` (or `null`), `requestedAt`, `waitingReason` (or `null`), `link` |

The reviewing admin, the admin who removed the role, the registry used and any review note are never sent.
`waitingReason` is set only when a self-service role waits for an admin because the account's email is not verified,
and then says so.

```json
{
  "eventId": "role-revoked:90",
  "source": "property-service",
  "eventVersion": 1,
  "eventType": "ROLE_REVOKED",
  "userId": "6f1c2d3e-0000-4000-8000-000000000090",
  "alertRuleId": null,
  "savedSearchId": null,
  "propertyId": null,
  "sourceChangeId": "role-grant-event:90",
  "occurredAt": "2026-12-21T14:00:00Z",
  "payload": {
    "roleGrantEventId": 90,
    "role": "lender",
    "reason": "Organization closed",
    "source": "ADMIN_REVOCATION",
    "revokedAt": "2026-12-21T14:00:00Z",
    "recipientEmail": "user@example.com",
    "link": {"path": "/settings", "query": {}}
  }
}
```

```json
{
  "eventId": "realtor-license-submitted:40:6f1c2d3e-0000-4000-8000-0000000000a1",
  "source": "property-service",
  "eventVersion": 1,
  "eventType": "REALTOR_LICENSE_SUBMITTED",
  "userId": "6f1c2d3e-0000-4000-8000-0000000000a1",
  "alertRuleId": null,
  "savedSearchId": null,
  "propertyId": null,
  "sourceChangeId": "realtor-license:40",
  "occurredAt": "2026-12-20T09:15:30.123456Z",
  "payload": {
    "verificationId": 40,
    "applicantEmail": "applicant@example.com",
    "licenseHolderName": "Ann Agent",
    "licensingState": "FL",
    "licenseNumber": "SL3456789",
    "submittedAt": "2026-12-20T09:15:30.123456Z",
    "link": {"path": "/admin/realtor-licenses", "query": {"status": "PENDING_REVIEW"}}
  }
}
```

The notification service checks every event and sends one that breaks these rules to the dead-letter queue:

| Code | Cause |
|---|---|
| `INVALID_ACCOUNT_NOTICE_TARGET` | an alert, saved search or property is set |
| `INVALID_ACCOUNT_NOTICE_PAYLOAD` | a field is missing, too long or not in the allowed values. `link.path` must start with a single `/` and hold only letters, digits, `/`, `_` and `-`, so a link can never leave the web app. `link.query` holds at most 5 entries. |
| `INCONSISTENT_ACCOUNT_NOTICE_PAYLOAD` | `eventId` or `sourceChangeId` does not match the payload ID (and, for admin notices, `userId`), or the payload time is after `occurredAt` |

## What people see

**In app** (`GET /api/notifications`). The `payload` of each notification is the event payload above.

| Event type | `title` | `message` |
|---|---|---|
| `REALTOR_LICENSE_SUBMITTED` | Realtor license waiting for review | applicant@example.com submitted the FL realtor license SL3456789 of Ann Agent for review. |
| `REALTOR_LICENSE_REJECTED` | Your realtor license was not verified | Your FL realtor license SL3456789 was not verified. Reason: The number does not match the name on the license. You can submit a corrected or renewed license in your settings. |
| `ROLE_REVOKED` | Your lender access was removed | Your lender access to GeoZentra was removed on 21 December 2026, 14:00 UTC. Reason: Organization closed. |
| `ROLE_REQUEST_PENDING` | Role request waiting for approval | applicant@example.com asked for lender access for Acme Mortgage. |

Without an account email, the admin notices say "A user" instead.

**Email**, subject *Your GeoZentra realtor license was not verified*:

```
Your realtor license was not verified.

Licensing state: FL
License number: SL3456789
Reviewed on: 21 December 2026, 14:00 UTC
Reason: The number does not match the name on the license.

You can submit a corrected or renewed license in your GeoZentra settings.
```

**Email**, subject *Your GeoZentra lender access was removed*:

```
Your lender access to GeoZentra was removed.

Removed on: 21 December 2026, 14:00 UTC
Reason: Organization closed.

The lender features are no longer available to your account. If GeoZentra is open, sign in again. If you think this
is a mistake, contact your GeoZentra administrator.
```

Both use the account-notice HTML layout, labelled *YOUR ACCOUNT*. Its footer now fits every account notice: the
email was sent because of a change to the GeoZentra account, and account notices are sent even when email
notifications are off.

## Frontend

The web app builds the target of a notification in `notificationUrl()` (`src/app/core/models/notification.ts`). For
the four event types above it should open `payload.link.path` with `payload.link.query` as query parameters. Nothing
else in the notification response changed.

## Settings

The account notices reuse the publisher settings of the verified-license notice; there is nothing new to set.

| Variable | Default | Meaning |
|---|---|---|
| `REALTOR_LICENSE_PUBLISHER_ENABLED` | value of `CONTACT_REQUEST_PUBLISHER_ENABLED`, else `false` | publish both outboxes to RabbitMQ |
| `ACCOUNT_NOTICE_ROUTING_KEY` | `accounts.v1` | routing key, same value in both services |
| `REALTOR_LICENSE_PUBLISH_POLL_DELAY_MILLIS` | 5000 | how often the outbox is read |
| `REALTOR_LICENSE_PUBLISH_BATCH_SIZE` | 20 | rows published per poll at most |
| `REALTOR_LICENSE_PUBLISH_MAX_ATTEMPTS` | 10 | failed attempts before a row is left `FAILED` |
| `REALTOR_LICENSE_PUBLISH_CONFIRM_TIMEOUT_SECONDS` | 10 | wait for each broker confirm |
| `REALTOR_LICENSE_PUBLISH_RETRY_BASE_SECONDS` | 30 | first retry delay, doubling up to 1 hour |

## Deployment

1. **notification-service first.** Flyway applies V6 on start. An older notification service would send the new
   event types to the dead-letter queue as `UNSUPPORTED_EVENT_TYPE`.
2. Apply **V78** to the property-service database by hand. V75 and V76 are reserved for open changes, and V77
   (building characteristics) is a separate change already in master.
3. Deploy property-service. The running version ignores the new table, so nothing is lost between steps 2 and 3.
   Without V78, the new version does not start (Hibernate checks the schema).

## Code

| Service | Where |
|---|---|
| property-service | Callers: `RealtorLicenseVerificationServiceImpl.submit`, `RealtorLicenseReviewServiceImpl.decide` (rejections), `RoleGrantServiceImpl.revoke` (admin and expiry removals), `RoleRequestServiceImpl.create` (requests left `PENDING`) |
| property-service | `AccountNotificationServiceImpl` (writes the outbox row), `AccountNotificationOutboxServiceImpl` (publishes it, one copy per admin), `AccountNotificationDeliveryConfig` (schedule), `KeycloakRoleServiceImpl.usersWithRealmRole`, `RabbitRealtorLicenseEventPublisherImpl` (shared publisher), `dto/AccountNotificationEventDTO`, `V78__add_account_notification_outbox.sql` |
| notification-service | `AlertEventDecoderServiceImpl.decodeAccountNotice`, `AlertEventConsumptionServiceImpl.consumeAccountNotice`, `AccountNoticeText` (titles, messages, emails), `dto/AccountNoticePayloadDTO` and its four payloads, `dto/NotificationLinkDTO`, `SesEmailProviderServiceImpl` (footer), `V6__support_account_notices.sql` |

## Not covered

* A role request that an admin approves or rejects, or that its user cancels, tells nobody. Admins keep the
  "waiting for approval" notification of a request that is no longer waiting.
* An admin who gets the admin role after an event was published does not see that event.

## Manual verification

Postman: `docs/postman/SCRUM-238-account-notifications.postman_collection.json` runs the steps below and checks each
notification. Set `baseUrl` and `notificationsUrl`, then run it in order, setting `access_token` to an
admin's token or the user's token as each request says.

With both services running against the same RabbitMQ, `REALTOR_LICENSE_PUBLISHER_ENABLED=true`, an admin token and a
user token:

1. Submit a license as the user: every admin's `GET /api/notifications` shows one *Realtor license waiting for review*.
2. Reject it as an admin with a `rejectionReason`: the user's inbox shows *Your realtor license was not verified*, and
   an email is queued (query below).
3. As the user, ask for the lender role: every admin sees one *Role request waiting for approval*.
4. Approve it, then remove the role with `POST /api/admin/users/{userId}/roles/lender/revoke` and a reason: the user
   sees *Your lender access was removed* and gets the email.

```sql
-- property-service
SELECT event_id, event_type, audience, status, attempts, last_error_code, sent_at
FROM account_notification_outbox ORDER BY id DESC LIMIT 10;

-- notification-service
SELECT event_type, title, recipient_keycloak_id, created_at FROM notifications ORDER BY id DESC LIMIT 10;
SELECT cadence, status, recipient_email, attempts, last_error_code, accepted_at
FROM notification_email_deliveries WHERE cadence = 'ACCOUNT' ORDER BY id DESC LIMIT 5;
```
