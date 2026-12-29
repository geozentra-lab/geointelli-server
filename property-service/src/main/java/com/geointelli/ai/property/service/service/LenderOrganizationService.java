package com.geointelli.ai.property.service.service;

import java.util.List;
import java.util.Optional;
import com.geointelli.ai.property.service.dto.LenderMemberDTO;
import com.geointelli.ai.property.service.dto.LenderMemberLookupDTO;
import com.geointelli.ai.property.service.dto.LenderOrganizationDTO;
import com.geointelli.ai.property.service.entity.LenderOrganization;

/** Explicit organization access; actor IDs are resolved from the authenticated token before starting a transaction. */
public interface LenderOrganizationService {
    LenderOrganizationDTO create(Long actor, String name);
    /**
     * SCRUM-241: the organization of a newly granted lender, named in their role request. Creates an organization
     * named {@code name} (trimmed) and owned by {@code ownerUserId}, unless the user already owns one; membership in
     * another organization does not count. Nothing is created for a blank name.
     *
     * @return the new organization, or empty when nothing was created
     */
    Optional<LenderOrganizationDTO> createForGrantedLender(Long ownerUserId, String name);
    List<LenderOrganizationDTO> list(Long actor);
    /**
     * Owner and members: everyone of the organization with email and names, the owner first, then the members by
     * user id. The accounts are read in one query. 404 for an outsider, before any account is read.
     */
    List<LenderMemberDTO> members(Long actor, Long organizationId);
    /**
     * Owner only: gives an existing account access to the organization. The account must hold the lender (or admin)
     * realm role in Keycloak, since every lender route needs it: 409 "This account is not a lender account."
     * otherwise, also when it has no Keycloak id or no longer exists in Keycloak, and 503 when Keycloak cannot be
     * asked; nobody is added in either case. The owner and existing members are a no-op without asking Keycloak.
     * 400 invalid userId, 403 member who is not the owner, 404 outsider or unknown account.
     */
    void addMember(Long actor, Long organizationId, Long userId);
    /**
     * Owner only: the account that uses this email (ignoring case), so the owner can add it as a member. 400 for a
     * missing or malformed email, 403 for a member who is not the owner, 404 for an outsider or when no account uses
     * the email.
     */
    LenderMemberLookupDTO lookupMember(Long actor, Long organizationId, String email);
    void removeMember(Long actor, Long organizationId, Long userId);
    /** Verifies membership. Writers lock the organization and recheck access until their transaction commits. */
    LenderOrganization requireAccess(Long actor, Long organizationId, boolean lock);
}

