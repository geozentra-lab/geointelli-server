package com.geointelli.ai.notification.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.geointelli.ai.notification.service.dto.NotificationLinkDTO;
import com.geointelli.ai.notification.service.dto.RealtorLicenseRejectedPayloadDTO;
import com.geointelli.ai.notification.service.dto.RealtorLicenseSubmittedPayloadDTO;
import com.geointelli.ai.notification.service.dto.RoleRequestPendingPayloadDTO;
import com.geointelli.ai.notification.service.dto.RoleRevokedPayloadDTO;

/** What the inbox and the email say for each account notice. */
class AccountNoticeTextTest {
    private static final Instant AT = Instant.parse("2026-12-21T14:05:00Z");
    private static final NotificationLinkDTO LINK = new NotificationLinkDTO("/settings", Map.of());

    @Test
    @DisplayName("Submitted license, to an admin: who submitted which license; never emailed")
    void submitted() {
        var text = AccountNoticeText.of(new RealtorLicenseSubmittedPayloadDTO(40L, "ann@example.com", "Ann Agent", "FL",
                "SL3456789", AT, LINK));

        assertEquals("Realtor license waiting for review", text.title());
        assertEquals("ann@example.com submitted the FL realtor license SL3456789 of Ann Agent for review.",
                text.message());
        assertNull(text.emailSubject());
        assertNull(text.emailBody());
        assertTrue(AccountNoticeText.of(new RealtorLicenseSubmittedPayloadDTO(40L, null, "Ann Agent", "FL",
                "SL3456789", AT, LINK)).message().startsWith("A user submitted"));
    }

    @Test
    @DisplayName("Rejected license, to the applicant: the license, the reason and what to do, in the app and by email")
    void rejected() {
        var text = AccountNoticeText.of(new RealtorLicenseRejectedPayloadDTO(40L, "FL", "SL3456789", AT,
                "  The number does not\n match the name  ", "ann@example.com", LINK));

        assertEquals("Your realtor license was not verified", text.title());
        assertEquals("Your FL realtor license SL3456789 was not verified. Reason: The number does not match the name. "
                + "You can submit a corrected or renewed license in your settings.", text.message());
        assertEquals("Your GeoZentra realtor license was not verified", text.emailSubject());
        assertTrue(text.emailBody().contains("Reason: The number does not match the name.\n"));
        assertTrue(text.emailBody().contains("Reviewed on: 21 December 2026, 14:05 UTC\n"));
    }

    @Test
    @DisplayName("Revoked role, to the user: which role, when and why, in the app and by email")
    void revoked() {
        var text = AccountNoticeText.of(new RoleRevokedPayloadDTO(90L, "lender", "Organization closed.",
                "ADMIN_REVOCATION", AT, "user@example.com", LINK));

        assertEquals("Your lender access was removed", text.title());
        assertEquals("Your lender access to GeoZentra was removed on 21 December 2026, 14:05 UTC. "
                + "Reason: Organization closed.", text.message());
        assertEquals("Your GeoZentra lender access was removed", text.emailSubject());
        assertTrue(text.emailBody().contains("Reason: Organization closed.\n"));
        assertTrue(text.emailBody().contains("sign in again"));
    }

    @Test
    @DisplayName("Waiting role request, to an admin: who asked for which role, for which organization and why it waits")
    void pending() {
        var text = AccountNoticeText.of(new RoleRequestPendingPayloadDTO(50L, "ann@example.com", "lender",
                "Acme Mortgage", AT, "Waiting for an admin's approval: the e-mail address of this account is not "
                        + "verified", LINK));

        assertEquals("Role request waiting for approval", text.title());
        assertEquals("ann@example.com asked for lender access for Acme Mortgage. Waiting for an admin's approval: the "
                + "e-mail address of this account is not verified.", text.message());
        assertNull(text.emailSubject());
        assertEquals("A user asked for investor access.", AccountNoticeText.of(new RoleRequestPendingPayloadDTO(51L,
                null, "investor", " ", AT, null, LINK)).message());
    }

    @Test
    @DisplayName("A message never exceeds what the notifications table stores, even past the payload's limits")
    void longMessageCut() {
        var text = AccountNoticeText.of(new RoleRequestPendingPayloadDTO(50L, "a".repeat(240) + "@example.com",
                "lender", "O".repeat(160), AT, "W".repeat(900), LINK));

        assertEquals(AccountNoticeText.MAX_MESSAGE_LENGTH, text.message().length());
        assertTrue(text.message().endsWith("..."));
    }
}
