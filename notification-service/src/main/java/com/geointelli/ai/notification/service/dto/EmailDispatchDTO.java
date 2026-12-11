package com.geointelli.ai.notification.service.dto;

/**
 * Immutable snapshot committed before contacting the email provider. Never
 * returned in the public API.
 *
 * @param accountNotice true for an account notice (SCRUM-222), sent whatever the recipient's email preferences;
 *                      false for alert and digest emails, which the recipient turned on
 */
public record EmailDispatchDTO(long id, int attempt, String recipient, String subject, String body,
        boolean accountNotice) {

    /** Alert or digest email, as before account notices existed. */
    public EmailDispatchDTO(long id, int attempt, String recipient, String subject, String body) {
        this(id, attempt, recipient, subject, body, false);
    }
}
