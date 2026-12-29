package com.geointelli.ai.notification.service.service.impl;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import com.geointelli.ai.notification.service.dto.AccountNoticePayloadDTO;
import com.geointelli.ai.notification.service.dto.RealtorLicenseRejectedPayloadDTO;
import com.geointelli.ai.notification.service.dto.RealtorLicenseSubmittedPayloadDTO;
import com.geointelli.ai.notification.service.dto.RoleRequestPendingPayloadDTO;
import com.geointelli.ai.notification.service.dto.RoleRevokedPayloadDTO;

/**
 * Wording of an account notice: the inbox title and message, and for a notice about the recipient's own account the
 * email. Notices to the admins are in-app only, so they have no email.
 *
 * @param title        inbox title, at most 160 characters
 * @param message      inbox message, at most 1000 characters
 * @param emailSubject subject of the email; null when the notice is not emailed
 * @param emailBody    plain-text email; null when the notice is not emailed
 */
record AccountNoticeText(String title, String message, String emailSubject, String emailBody) {
    /** Longest inbox message the notifications table stores. */
    static final int MAX_MESSAGE_LENGTH = 1000;
    /** Date and time as shown to the user, for example "11 December 2026, 10:15 UTC". */
    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm 'UTC'", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    static AccountNoticeText of(AccountNoticePayloadDTO notice) {
        if (notice instanceof RealtorLicenseSubmittedPayloadDTO submitted)
            return submitted(submitted);
        if (notice instanceof RealtorLicenseRejectedPayloadDTO rejected)
            return rejected(rejected);
        if (notice instanceof RoleRevokedPayloadDTO revoked)
            return revoked(revoked);
        return pending((RoleRequestPendingPayloadDTO) notice);
    }

    private static AccountNoticeText submitted(RealtorLicenseSubmittedPayloadDTO notice) {
        return inApp("Realtor license waiting for review", who(notice.applicantEmail()) + " submitted the "
                + notice.licensingState() + " realtor license " + notice.licenseNumber() + " of "
                + notice.licenseHolderName() + " for review.");
    }

    private static AccountNoticeText rejected(RealtorLicenseRejectedPayloadDTO notice) {
        String license = notice.licensingState() + " realtor license " + notice.licenseNumber();
        String reason = sentence(notice.rejectionReason());
        return new AccountNoticeText("Your realtor license was not verified",
                limit("Your " + license + " was not verified. Reason: " + reason
                        + " You can submit a corrected or renewed license in your settings."),
                "Your GeoZentra realtor license was not verified",
                "Your realtor license was not verified.\n\n"
                        + "Licensing state: " + notice.licensingState() + "\n"
                        + "License number: " + notice.licenseNumber() + "\n"
                        + "Reviewed on: " + WHEN.format(notice.decidedAt()) + "\n"
                        + "Reason: " + reason + "\n\n"
                        + "You can submit a corrected or renewed license in your GeoZentra settings.\n");
    }

    private static AccountNoticeText revoked(RoleRevokedPayloadDTO notice) {
        String reason = sentence(notice.reason());
        String when = WHEN.format(notice.revokedAt());
        return new AccountNoticeText("Your " + notice.role() + " access was removed",
                limit("Your " + notice.role() + " access to GeoZentra was removed on " + when + ". Reason: " + reason),
                "Your GeoZentra " + notice.role() + " access was removed",
                "Your " + notice.role() + " access to GeoZentra was removed.\n\n"
                        + "Removed on: " + when + "\n"
                        + "Reason: " + reason + "\n\n"
                        + "The " + notice.role() + " features are no longer available to your account. If GeoZentra "
                        + "is open, sign in again. If you think this is a mistake, contact your GeoZentra "
                        + "administrator.\n");
    }

    private static AccountNoticeText pending(RoleRequestPendingPayloadDTO notice) {
        String organization = notice.organizationName() == null || notice.organizationName().isBlank() ? ""
                : " for " + notice.organizationName().strip();
        String waiting = notice.waitingReason() == null || notice.waitingReason().isBlank() ? ""
                : " " + sentence(notice.waitingReason());
        return inApp("Role request waiting for approval",
                who(notice.applicantEmail()) + " asked for " + notice.role() + " access" + organization + "."
                        + waiting);
    }

    private static AccountNoticeText inApp(String title, String message) {
        return new AccountNoticeText(title, limit(message), null, null);
    }

    private static String who(String email) {
        return email == null || email.isBlank() ? "A user" : email.strip();
    }

    /** The text on one line, ending with a full stop. */
    private static String sentence(String text) {
        String line = text.strip().replaceAll("\\s+", " ");
        return line.endsWith(".") || line.endsWith("!") || line.endsWith("?") ? line : line + ".";
    }

    /** The message cut to what the table stores, which only very long names and reasons reach. */
    private static String limit(String message) {
        return message.length() <= MAX_MESSAGE_LENGTH ? message
                : message.substring(0, MAX_MESSAGE_LENGTH - 3).stripTrailing() + "...";
    }

    /** For tests: the date and time as the notice shows it. */
    static String when(Instant instant) {
        return WHEN.format(instant);
    }
}
