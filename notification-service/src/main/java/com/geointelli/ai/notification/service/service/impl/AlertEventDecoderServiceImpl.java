package com.geointelli.ai.notification.service.service.impl;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import com.geointelli.ai.notification.service.config.NotificationProperties;
import com.geointelli.ai.notification.service.dto.AlertEventEnvelopeDTO;
import com.geointelli.ai.notification.service.dto.DecodedAlertEventDTO;
import com.geointelli.ai.notification.service.dto.NewMatchPayloadDTO;
import com.geointelli.ai.notification.service.dto.ContactRequestPayloadDTO;
import com.geointelli.ai.notification.service.dto.RealtorLicenseVerifiedPayloadDTO;
import com.geointelli.ai.notification.service.dto.ValuationChangePayloadDTO;
import com.geointelli.ai.notification.service.exception.InvalidAlertEventException;
import com.geointelli.ai.notification.service.service.AlertEventDecoderService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Supports NEW_MATCH, CONTACT_REQUEST, VALUATION_CHANGED and REALTOR_LICENSE_VERIFIED v1 events; future
 * types/versions are
 * retained in the DLQ for recovery.
 */
@Service
public class AlertEventDecoderServiceImpl implements AlertEventDecoderService {
    /** Account notice sent when an admin verifies a realtor license (SCRUM-222). */
    public static final String REALTOR_LICENSE_VERIFIED = "REALTOR_LICENSE_VERIFIED";

    private final JsonMapper json;
    private final Validator validator;
    private final NotificationProperties settings;

    public AlertEventDecoderServiceImpl(@Qualifier("notificationEventMapper") JsonMapper json,
            Validator validator, NotificationProperties settings) {
        this.json = json;
        this.validator = validator;
        this.settings = settings;
    }

    @Override
    public DecodedAlertEventDTO decode(byte[] body) {
        if (body == null || body.length == 0 || body.length > settings.getMaxBodyBytes())
            throw invalid("INVALID_MESSAGE_SIZE");
        AlertEventEnvelopeDTO event;
        try {
            event = json.readValue(body, AlertEventEnvelopeDTO.class);
        } catch (RuntimeException badJson) {
            throw invalid("INVALID_EVENT_JSON");
        }
        if (event == null || !validator.validate(event).isEmpty())
            throw invalid("INVALID_ENVELOPE");
        if (!"property-service".equals(event.source()) || event.eventVersion() != 1)
            throw invalid("UNSUPPORTED_SOURCE_OR_VERSION");
        if ("CONTACT_REQUEST".equals(event.eventType()))
            return decodeContact(event);
        if ("VALUATION_CHANGED".equals(event.eventType()))
            return decodeValuation(event);
        if (REALTOR_LICENSE_VERIFIED.equals(event.eventType()))
            return decodeLicense(event);
        // Alert rules remain mandatory for NEW_MATCH; contact requests are not alert
        // rules.
        if ("NEW_MATCH".equals(event.eventType()) && event.alertRuleId() == null)
            throw invalid("INVALID_ENVELOPE");
        if (!"NEW_MATCH".equals(event.eventType()))
            throw invalid("UNSUPPORTED_EVENT_TYPE");
        if (event.savedSearchId() == null || event.propertyId() != null || !event.payload().isObject())
            throw invalid("INVALID_NEW_MATCH_TARGET");
        NewMatchPayloadDTO payload;
        try {
            payload = json.treeToValue(event.payload(), NewMatchPayloadDTO.class);
        } catch (RuntimeException badPayload) {
            throw invalid("INVALID_NEW_MATCH_PAYLOAD");
        }
        if (!validator.validate(payload).isEmpty())
            throw invalid("INVALID_NEW_MATCH_PAYLOAD");
        int preview = payload.propertyIds().size();
        if (payload.newMatchCount() > payload.matchedCount() || payload.newMatchCount() < preview
                || payload.previewTruncated() != (payload.newMatchCount() > preview)
                || new HashSet<>(payload.propertyIds()).size() != preview
                || payload.observationStartedAt().isAfter(payload.observationFinishedAt())
                || payload.observationFinishedAt().isAfter(event.occurredAt()))
            throw invalid("INCONSISTENT_NEW_MATCH_PAYLOAD");
        try {
            String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(sorted(json.valueToTree(event))).getBytes(StandardCharsets.UTF_8)));
            return new DecodedAlertEventDTO(event, payload, fingerprint);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private DecodedAlertEventDTO decodeContact(AlertEventEnvelopeDTO event) {
        if (event.alertRuleId() != null || event.savedSearchId() != null || event.propertyId() == null
                || !event.payload().isObject())
            throw invalid("INVALID_CONTACT_TARGET");
        ContactRequestPayloadDTO payload;
        try {
            payload = json.treeToValue(event.payload(), ContactRequestPayloadDTO.class);
        } catch (RuntimeException invalidPayload) {
            throw invalid("INVALID_CONTACT_PAYLOAD");
        }
        if (payload == null || !validator.validate(payload).isEmpty()
                || ((payload.contactEmail() == null || payload.contactEmail().isBlank())
                        && (payload.contactPhone() == null || payload.contactPhone().isBlank())))
            throw invalid("INVALID_CONTACT_PAYLOAD");
        if (!event.propertyId().equals(payload.propertyId())
                || !event.eventId().equals("property-contact-" + payload.contactRequestId())
                || !event.sourceChangeId().equals("contact-request:" + payload.contactRequestId()))
            throw invalid("INCONSISTENT_CONTACT_PAYLOAD");
        try {
            String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(sorted(json.valueToTree(event))).getBytes(StandardCharsets.UTF_8)));
            return new DecodedAlertEventDTO(event, null, fingerprint, payload);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private DecodedAlertEventDTO decodeValuation(AlertEventEnvelopeDTO event) {
        if (event.alertRuleId() == null || event.propertyId() == null || !event.payload().isObject())
            throw invalid("INVALID_VALUATION_TARGET");
        ValuationChangePayloadDTO payload;
        try {
            payload = json.treeToValue(event.payload(), ValuationChangePayloadDTO.class);
        } catch (RuntimeException error) {
            throw invalid("INVALID_VALUATION_PAYLOAD");
        }
        if (payload == null || !validator.validate(payload).isEmpty())
            throw invalid("INVALID_VALUATION_PAYLOAD");
        BigDecimal amount = payload.newValuation().value().subtract(payload.oldValuation().value());
        BigDecimal percent = amount.multiply(BigDecimal.valueOf(100)).divide(payload.oldValuation().value(), 4,
                RoundingMode.HALF_UP);
        String direction = amount.signum() > 0 ? "INCREASE" : "DECREASE";
        if (amount.signum() == 0 || payload.newValuation().historyId() <= payload.oldValuation().historyId()
                || payload.newValuation().runId() == null || payload.newValuation().runId().isBlank()
                || amount.compareTo(payload.changeAmount()) != 0 || percent.compareTo(payload.changePercent()) != 0
                || !direction.equals(payload.direction())
                || (!"ANY".equals(payload.configuredDirection()) && !direction.equals(payload.configuredDirection()))
                || amount.abs().multiply(BigDecimal.valueOf(100)).compareTo(
                        payload.oldValuation().value().multiply(payload.minimumChangePercent())) < 0
                || payload.observationStartedAt().isAfter(payload.observationFinishedAt())
                || payload.observationFinishedAt().isAfter(event.occurredAt())
                || payload.oldValuation().loadedAt().isAfter(event.occurredAt())
                || payload.newValuation().loadedAt().isAfter(event.occurredAt())
                || !event.sourceChangeId()
                        .equals("valuation:" + event.propertyId() + ":history:" + payload.newValuation().historyId()))
            throw invalid("INCONSISTENT_VALUATION_PAYLOAD");
        try {
            String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(sorted(json.valueToTree(event))).getBytes(StandardCharsets.UTF_8)));
            return new DecodedAlertEventDTO(event, null, fingerprint, null, payload);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    /**
     * REALTOR_LICENSE_VERIFIED (SCRUM-222): an account notice for the applicant, about no alert rule, saved search or
     * property. The event and source-change IDs must be the ones property-service derives from the submission ID, so
     * a retried event keeps its identity.
     */
    private DecodedAlertEventDTO decodeLicense(AlertEventEnvelopeDTO event) {
        if (event.alertRuleId() != null || event.savedSearchId() != null || event.propertyId() != null
                || !event.payload().isObject())
            throw invalid("INVALID_LICENSE_TARGET");
        RealtorLicenseVerifiedPayloadDTO payload;
        try {
            payload = json.treeToValue(event.payload(), RealtorLicenseVerifiedPayloadDTO.class);
        } catch (RuntimeException invalidPayload) {
            throw invalid("INVALID_LICENSE_PAYLOAD");
        }
        if (payload == null || !validator.validate(payload).isEmpty())
            throw invalid("INVALID_LICENSE_PAYLOAD");
        if (!event.eventId().equals("realtor-license-verified:" + payload.verificationId())
                || !event.sourceChangeId().equals("realtor-license:" + payload.verificationId())
                || payload.decidedAt().isAfter(event.occurredAt()))
            throw invalid("INCONSISTENT_LICENSE_PAYLOAD");
        try {
            String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(sorted(json.valueToTree(event))).getBytes(StandardCharsets.UTF_8)));
            return new DecodedAlertEventDTO(event, null, fingerprint, null, null, payload);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    /**
     * Object-key order and whitespace do not change the fingerprint; array order
     * remains significant.
     */
    private JsonNode sorted(JsonNode value) {
        if (value.isObject()) {
            ObjectNode result = json.createObjectNode();
            Map<String, JsonNode> fields = new TreeMap<>();
            for (Map.Entry<String, JsonNode> field : value.properties())
                fields.put(field.getKey(), field.getValue());
            for (Map.Entry<String, JsonNode> field : fields.entrySet())
                result.set(field.getKey(), sorted(field.getValue()));
            return result;
        }
        if (value.isArray()) {
            ArrayNode result = json.createArrayNode();
            for (JsonNode child : value)
                result.add(sorted(child));
            return result;
        }
        return value;
    }

    private InvalidAlertEventException invalid(String code) {
        return new InvalidAlertEventException(code);
    }
}
