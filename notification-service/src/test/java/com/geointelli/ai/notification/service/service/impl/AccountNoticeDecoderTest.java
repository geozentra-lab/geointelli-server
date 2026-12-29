package com.geointelli.ai.notification.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.geointelli.ai.notification.service.EventTestFixtures;
import com.geointelli.ai.notification.service.dto.DecodedAlertEventDTO;
import com.geointelli.ai.notification.service.dto.RealtorLicenseRejectedPayloadDTO;
import com.geointelli.ai.notification.service.dto.RealtorLicenseSubmittedPayloadDTO;
import com.geointelli.ai.notification.service.dto.RoleRequestPendingPayloadDTO;
import com.geointelli.ai.notification.service.dto.RoleRevokedPayloadDTO;
import com.geointelli.ai.notification.service.exception.InvalidAlertEventException;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

/** The account notices: their IDs must be the ones derived from the change, and they name no alert or property. */
public class AccountNoticeDecoderTest {
    static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    final AlertEventDecoderServiceImpl decoder = EventTestFixtures.decoder(FACTORY);

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    public static String fixture(String name) throws IOException {
        try (var stream = AccountNoticeDecoderTest.class.getResourceAsStream("/" + name + "-v1.json")) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private DecodedAlertEventDTO decode(String json) {
        return decoder.decode(json.getBytes(StandardCharsets.UTF_8));
    }

    private void reject(String name, String from, String to, String code) throws IOException {
        String json = fixture(name);
        assertTrue(json.contains(from), from);
        var error = assertThrows(InvalidAlertEventException.class,
                () -> decode(json.replaceFirst(Pattern.quote(from), Matcher.quoteReplacement(to))));
        assertEquals(code, error.getMessage());
    }

    @Test
    @DisplayName("Each notice type decodes to its own payload and no other")
    void decodesEachType() throws Exception {
        var submitted = decode(fixture("realtor-license-submitted"));
        var rejected = decode(fixture("realtor-license-rejected"));
        var revoked = decode(fixture("role-revoked"));
        var pending = decode(fixture("role-request-pending"));

        assertInstanceOf(RealtorLicenseSubmittedPayloadDTO.class, submitted.accountNotice());
        assertInstanceOf(RealtorLicenseRejectedPayloadDTO.class, rejected.accountNotice());
        assertInstanceOf(RoleRevokedPayloadDTO.class, revoked.accountNotice());
        assertInstanceOf(RoleRequestPendingPayloadDTO.class, pending.accountNotice());
        for (var event : new DecodedAlertEventDTO[] {submitted, rejected, revoked, pending}) {
            assertNull(event.payload());
            assertNull(event.contactPayload());
            assertNull(event.valuationPayload());
            assertNull(event.licensePayload());
        }
        assertEquals("/admin/role-requests", pending.accountNotice().link().path());
        assertEquals("lender", pending.accountNotice().link().query().get("role"));
        assertEquals("applicant@example.com", rejected.accountNotice().recipientEmail());
        // notices to the admins are never emailed, whatever the payload holds
        assertNull(submitted.accountNotice().recipientEmail());
    }

    @Test
    @DisplayName("Key order and spacing do not change the fingerprint; another admin's copy has its own")
    void fingerprint() throws Exception {
        String json = fixture("realtor-license-submitted");
        String other = json.replace("kc-admin-1", "kc-admin-2");

        assertEquals(decode(json).fingerprint(), decode(json.replace("\n  ", "\n      ")).fingerprint());
        assertNotEquals(decode(json).fingerprint(), decode(other).fingerprint());
    }

    @Test
    @DisplayName("A copy for an admin must name that admin in its event ID")
    void adminCopyNamesItsRecipient() throws Exception {
        reject("realtor-license-submitted", "\"userId\": \"kc-admin-1\"", "\"userId\": \"kc-admin-2\"",
                "INCONSISTENT_ACCOUNT_NOTICE_PAYLOAD");
        reject("role-request-pending", "role-request-pending:50:kc-admin-1", "role-request-pending:50",
                "INCONSISTENT_ACCOUNT_NOTICE_PAYLOAD");
    }

    @ParameterizedTest
    @ValueSource(strings = {"realtor-license-submitted", "realtor-license-rejected", "role-revoked",
            "role-request-pending"})
    @DisplayName("A notice names no alert rule, saved search or property")
    void noAlertTarget(String name) throws Exception {
        reject(name, "\"alertRuleId\": null", "\"alertRuleId\": 3", "INVALID_ACCOUNT_NOTICE_TARGET");
        reject(name, "\"savedSearchId\": null", "\"savedSearchId\": 3", "INVALID_ACCOUNT_NOTICE_TARGET");
        reject(name, "\"propertyId\": null", "\"propertyId\": 3", "INVALID_ACCOUNT_NOTICE_TARGET");
    }

    @Test
    @DisplayName("Event and source-change IDs must be derived from the change the payload names")
    void identityMatchesTheChange() throws Exception {
        reject("realtor-license-rejected", "\"verificationId\": 40", "\"verificationId\": 41",
                "INCONSISTENT_ACCOUNT_NOTICE_PAYLOAD");
        reject("role-revoked", "role-grant-event:90", "role-grant-event:91", "INCONSISTENT_ACCOUNT_NOTICE_PAYLOAD");
        reject("role-revoked", "\"occurredAt\": \"2026-12-21T14:00:00Z\"", "\"occurredAt\": \"2026-12-21T13:00:00Z\"",
                "INCONSISTENT_ACCOUNT_NOTICE_PAYLOAD");
    }

    @Test
    @DisplayName("A link must stay inside the app, and the payload must be complete")
    void payloadValidated() throws Exception {
        reject("role-revoked", "\"path\": \"/settings\"", "\"path\": \"https://evil.example/settings\"",
                "INVALID_ACCOUNT_NOTICE_PAYLOAD");
        reject("role-revoked", "\"path\": \"/settings\"", "\"path\": \"//evil\"",
                "INVALID_ACCOUNT_NOTICE_PAYLOAD");
        reject("role-revoked", "\"role\": \"lender\"", "\"role\": \"admin\"", "INVALID_ACCOUNT_NOTICE_PAYLOAD");
        reject("realtor-license-rejected", "\"rejectionReason\": \"The number does not match the name on the license\"",
                "\"rejectionReason\": \" \"", "INVALID_ACCOUNT_NOTICE_PAYLOAD");
        reject("role-request-pending", "\"link\": {\"path\": \"/admin/role-requests\", \"query\": {\"status\": "
                + "\"PENDING\", \"role\": \"lender\"}}", "\"link\": null", "INVALID_ACCOUNT_NOTICE_PAYLOAD");
    }
}
