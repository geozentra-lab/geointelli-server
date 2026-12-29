package com.geointelli.ai.notification.service.dto;

/**
 * Validated event and canonical fingerprint; identical JSON object key order is
 * not required. At most one of the typed payloads is set, matching the event type.
 */
public record DecodedAlertEventDTO(AlertEventEnvelopeDTO envelope, NewMatchPayloadDTO payload, String fingerprint,
        ContactRequestPayloadDTO contactPayload, ValuationChangePayloadDTO valuationPayload,
        RealtorLicenseVerifiedPayloadDTO licensePayload, AccountNoticePayloadDTO accountNotice) {
    public DecodedAlertEventDTO(AlertEventEnvelopeDTO envelope, NewMatchPayloadDTO payload, String fingerprint) {
        this(envelope, payload, fingerprint, null, null, null, null);
    }

    /** Keeps the existing contact-event construction contract. */
    public DecodedAlertEventDTO(AlertEventEnvelopeDTO envelope, NewMatchPayloadDTO payload, String fingerprint,
            ContactRequestPayloadDTO contactPayload) {
        this(envelope, payload, fingerprint, contactPayload, null, null, null);
    }

    /** Keeps the existing valuation-event construction contract. */
    public DecodedAlertEventDTO(AlertEventEnvelopeDTO envelope, NewMatchPayloadDTO payload, String fingerprint,
            ContactRequestPayloadDTO contactPayload, ValuationChangePayloadDTO valuationPayload) {
        this(envelope, payload, fingerprint, contactPayload, valuationPayload, null, null);
    }

    /** Keeps the existing license-verified construction contract. */
    public DecodedAlertEventDTO(AlertEventEnvelopeDTO envelope, NewMatchPayloadDTO payload, String fingerprint,
            ContactRequestPayloadDTO contactPayload, ValuationChangePayloadDTO valuationPayload,
            RealtorLicenseVerifiedPayloadDTO licensePayload) {
        this(envelope, payload, fingerprint, contactPayload, valuationPayload, licensePayload, null);
    }

    /** An account notice: no other payload is set. */
    public static DecodedAlertEventDTO accountNotice(AlertEventEnvelopeDTO envelope, String fingerprint,
            AccountNoticePayloadDTO notice) {
        return new DecodedAlertEventDTO(envelope, null, fingerprint, null, null, null, notice);
    }
}
