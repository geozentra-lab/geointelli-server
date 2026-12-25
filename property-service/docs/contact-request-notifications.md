# Contact-request notification: who asked about which address

When a user sends a contact request (`POST /api/contact-requests`), property-service stores a `CONTACT_REQUEST` event
in its outbox and publishes it to RabbitMQ; notification-service turns it into an in-app notification (and an email
line, when the realtor has email on) for the chosen professional.

Before, the message named only the internal property ID: "A user requested contact about property 828. Open
GeoZentra to view the request and contact details." Now the event also carries the property's street address and
city, and the message names the requester and the address:

> Jane Doe asked about 13111 SW 82nd St, Miami. Open GeoZentra to view the request and contact details.

## Event contract (`CONTACT_REQUEST`, `eventVersion` 1)

The envelope is unchanged. The payload gains two optional fields; everything else is as before.

| Field | Type | Meaning |
|---|---|---|
| `contactRequestId`, `leadId`, `propertyId` | integer | unchanged |
| `contactName`, `contactEmail`, `contactPhone`, `message` | string | unchanged |
| `propertyAddress` | string or null | **new**: the street address of the property (`addresses.address`), trimmed |
| `propertyCity` | string or null | **new**: its city (`addresses.city`), trimmed |

```json
"payload": {
  "contactRequestId": 1, "leadId": 2, "propertyId": 100,
  "contactName": "Jane Doe", "contactEmail": "jane@example.com", "contactPhone": null,
  "message": "Arrange a viewing",
  "propertyAddress": "13111 SW 82nd St", "propertyCity": "Miami"
}
```

- Both fields are null when the property has no address row, and each is null when its column is empty or blank.
- They are read in the query that already checked that the property exists (`PropertyRepository.findContactAddress`,
  a `LEFT JOIN` from `properties` to `addresses`), so a request makes no extra query. The same query reads the
  property's state through its county (`stateCode`), in which the chosen realtor must be licensed
  (see `onboarding-role-grants.md`).
- They are frozen in the outbox event at submission: a later address change does not change a sent or retried event.
- `eventVersion` stays 1. The fields are additive: notification-service reads events with a mapper that ignores
  unknown fields, and a field that is missing is read as null. They are display text only: a missing, blank or
  overlong value never makes an event invalid (it is not dead-lettered); the message then falls back as below.

## Notification text (notification-service)

The title stays **"New property contact request"**. The message is built by `ContactRequestNotificationText`; it
always ends with " Open GeoZentra to view the request and contact details."

| Event | Message starts with |
|---|---|
| street address and city | `{name} asked about {address}, {city}.` |
| street address, no city | `{name} asked about {address}.` |
| no street address | `A user requested contact about property {propertyId}.` (the old text, word for word) |

- "No street address" covers every event sent before this change and a property without an address.
- `{name}` is `contactName`; when it is blank, "A user".
- Values are shown on one line (runs of spaces and line breaks become one space). A street address or city longer
  than 255 characters is treated as missing. No second period is added after an address that ends with one.
- The email uses the same text: each item of the immediate email or digest is the line
  `New property contact request: {message}`. The email subject ("New GeoZentra alert" / "Your GeoZentra alert
  digest") does not change.
- Nothing new is logged. The contact email and phone are not in the message; they stay in the payload, as before.

## Inbox API (`GET /api/notifications`)

For a contact request created after this change, `message` has the new wording and `payload` has the two new keys.
`title`, `eventType`, `propertyId` and every other field are unchanged. Notifications already stored keep their text.

## Deploying

Either service can go first:

- property-service first: notification-service (old) ignores the two new fields and writes the old message.
- notification-service first: events from property-service (old) have no address, so the old message is kept.

No migration: the outbox stores the event as JSON text and the inbox stores the payload as JSONB.

## Tests

- property-service: `ContactRequestEventPayloadTest` (payload with address and city, nulls without an address,
  blank values, round trip, 404 without saving), `ContactAddressLookupTest` (the query on H2), and
  `ContactRequestServiceImplTest` (PostgreSQL, opt-in) checks the stored outbox event.
- notification-service: `ContactRequestNotificationTextTest` (old fixture keeps the exact text, new fixture names
  buyer and address, fallbacks, round trip of an old payload without the new fields, the previous payload contract
  reading a new payload); `ContactRequestNotificationIntegrationTest` and `NotificationEmailIntegrationTest`
  (PostgreSQL, opt-in) check the stored message and the email line.
