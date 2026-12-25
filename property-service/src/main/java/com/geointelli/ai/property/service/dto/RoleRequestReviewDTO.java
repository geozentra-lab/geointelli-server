package com.geointelli.ai.property.service.dto;

import java.time.Instant;
import io.swagger.v3.oas.annotations.media.Schema;
import com.geointelli.ai.property.service.entity.RoleRequestStatus;

/**
 * A role request as the reviewing admin sees it (SCRUM-204): the applicant's request plus who they are and who
 * decided.
 *
 * @param id               request id
 * @param userId           applicant
 * @param applicantEmail   applicant e-mail from the user profile; null when unknown
 * @param role             investor or lender
 * @param status           PENDING, APPROVED, REJECTED, CANCELLED or REVOKED
 * @param organizationName organization named in a lender request
 * @param note             the applicant's note
 * @param decisionReason   the admin's reason; while PENDING, why a self-service role was not granted at once (the
 *                         applicant's e-mail address is not verified), otherwise null
 * @param decidedByUserId  deciding admin (the applicant for a cancellation); null while PENDING or for a
 *                         self-service grant. A REVOKED request keeps the admin who approved it: the admin who
 *                         revoked the role is in the user's role grant history
 *                         ({@code GET /api/admin/users/{userId}/role-grants}, the ADMIN_REVOCATION row)
 * @param decidedByEmail   account e-mail of the user in decidedByUserId (SCRUM-239), so the approver for a REVOKED
 *                         request; null when decidedByUserId is null or the account has none
 * @param createdAt        when it was requested
 * @param decidedAt        when it was decided (approved, for a REVOKED request); null while PENDING
 */
@Schema(description = "A role request in the admin review queue")
public record RoleRequestReviewDTO(Long id, Long userId, String applicantEmail, String role, RoleRequestStatus status,
                                   String organizationName, String note, String decisionReason, Long decidedByUserId,
                                   String decidedByEmail, Instant createdAt, Instant decidedAt) {
}
