package com.geointelli.ai.property.service.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One person of a lender organization, as listed by GET /api/lender/organizations/{organizationId}/members: the owner
 * first, then the members by user id.
 *
 * @param userId    local user id, the one DELETE .../members/{userId} takes
 * @param email     email of the account; null when the account has none
 * @param firstName first name; null when unknown
 * @param lastName  last name; null when unknown
 * @param owner     true for the organization owner, who cannot be removed; false for every member
 */
@Schema(description = "A person of the lender organization: the owner or a member")
public record LenderMemberDTO(
    @Schema(description = "Local user id; DELETE .../members/{userId} takes it", example = "95")
    Long userId,
    @Schema(description = "Email of the account; null when the account has none", nullable = true,
        example = "colleague@bank.example")
    String email,
    @Schema(description = "First name; null when unknown", nullable = true, example = "Cleo")
    String firstName,
    @Schema(description = "Last name; null when unknown", nullable = true, example = "Banks")
    String lastName,
    @Schema(description = "True for the organization owner (listed first, cannot be removed), false for a member",
        example = "false")
    boolean owner) {}
