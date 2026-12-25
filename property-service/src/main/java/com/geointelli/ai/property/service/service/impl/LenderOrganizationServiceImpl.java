package com.geointelli.ai.property.service.service.impl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.config.ApplicationRoles;
import com.geointelli.ai.property.service.dto.LenderMemberDTO;
import com.geointelli.ai.property.service.dto.LenderMemberLookupDTO;
import com.geointelli.ai.property.service.dto.LenderOrganizationDTO;
import com.geointelli.ai.property.service.entity.LenderOrganization;
import com.geointelli.ai.property.service.entity.LenderOrganizationMember;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;
import com.geointelli.ai.property.service.repository.LenderOrganizationMemberRepository;
import com.geointelli.ai.property.service.repository.LenderOrganizationRepository;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.KeycloakRoleService;
import com.geointelli.ai.property.service.service.LenderOrganizationService;
import com.geointelli.ai.property.service.util.UserEmails;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Serializes membership changes and application writes for each organization, across application instances. */
@Slf4j
@Service
@Transactional
@RequiredArgsConstructor
public class LenderOrganizationServiceImpl implements LenderOrganizationService {
    private final LenderOrganizationRepository organizations;
    private final LenderOrganizationMemberRepository memberships;
    private final UserRepository users;
    private final KeycloakRoleService keycloakRoles;

    @Override
    public LenderOrganizationDTO create(Long actor, String name) {
        if (name == null || name.isBlank() || name.trim().length() > 160)
            throw new IllegalArgumentException("name is required and must be at most 160 characters");
        LenderOrganization organization = new LenderOrganization();
        organization.setName(name.trim());
        organization.setOwnerUserId(actor);
        organizations.saveAndFlush(organization);
        return dto(organization);
    }

    @Override
    public Optional<LenderOrganizationDTO> createForGrantedLender(Long ownerUserId, String name) {
        if (name == null || name.isBlank() || organizations.existsByOwnerUserId(ownerUserId))
            return Optional.empty();
        LenderOrganizationDTO created = create(ownerUserId, name);
        log.info("Lender organization {} created for user {} from their role request", created.id(), ownerUserId);
        return Optional.of(created);
    }

    @Override
    public List<LenderOrganizationDTO> list(Long actor) {
        List<LenderOrganizationDTO> result = new ArrayList<>();
        for (LenderOrganization organization : organizations.findAllVisible(actor)) result.add(dto(organization));
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<LenderMemberDTO> members(Long actor, Long organizationId) {
        LenderOrganization organization = requireAccess(actor, organizationId, false);
        Long ownerId = organization.getOwnerUserId();
        List<Long> ids = new ArrayList<>();
        ids.add(ownerId);
        for (LenderOrganizationMember member : memberships.findByOrganizationIdOrderByUserId(organizationId))
            ids.add(member.getUserId());
        Map<Long, User> accounts = new HashMap<>();
        for (User user : users.findAllById(ids)) accounts.put(user.getId(), user);
        List<LenderMemberDTO> result = new ArrayList<>();
        for (Long id : ids) {
            User user = accounts.get(id);
            boolean owner = id.equals(ownerId);
            result.add(user == null ? new LenderMemberDTO(id, null, null, null, owner)
                : new LenderMemberDTO(id, user.getEmail(), user.getFirstName(), user.getLastName(), owner));
        }
        return result;
    }

    /**
     * Keycloak is asked before the organization is locked, so a slow answer does not hold up the organization's other
     * writes; the owner and the membership are checked again under the lock.
     */
    @Override
    public void addMember(Long actor, Long organizationId, Long userId) {
        requireOwner(actor, organizationId, false);
        if (userId == null || userId <= 0) throw new IllegalArgumentException("userId must be positive");
        User candidate = users.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        if (actor.equals(userId) || memberships.existsByOrganizationIdAndUserId(organizationId, userId)) return;
        requireLenderAccount(candidate);
        requireOwner(actor, organizationId);
        if (memberships.existsByOrganizationIdAndUserId(organizationId, userId)) return;
        LenderOrganizationMember member = new LenderOrganizationMember();
        member.setOrganizationId(organizationId);
        member.setUserId(userId);
        memberships.saveAndFlush(member);
    }

    @Override
    @Transactional(readOnly = true)
    public LenderMemberLookupDTO lookupMember(Long actor, Long organizationId, String email) {
        LenderOrganization organization = requireOwner(actor, organizationId, false);
        User user = users.findFirstByEmailIgnoreCaseOrderByIdDesc(UserEmails.forLookup(email))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No account uses this email"));
        boolean member = organization.getOwnerUserId().equals(user.getId())
            || memberships.existsByOrganizationIdAndUserId(organizationId, user.getId());
        return new LenderMemberLookupDTO(user.getId(), user.getEmail(), user.getFirstName(), user.getLastName(), member);
    }

    @Override
    public void removeMember(Long actor, Long organizationId, Long userId) {
        LenderOrganization organization = requireOwner(actor, organizationId);
        if (organization.getOwnerUserId().equals(userId))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The organization owner cannot be removed");
        memberships.findByOrganizationIdAndUserId(organizationId, userId).ifPresent(memberships::delete);
    }

    @Override
    public LenderOrganization requireAccess(Long actor, Long organizationId, boolean lock) {
        if (actor == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication is required");
        if (organizationId == null || organizationId <= 0)
            throw new IllegalArgumentException("organizationId must be positive");
        LenderOrganization organization = organizations.findById(organizationId).orElseThrow(this::notFound);
        verifyMember(actor, organization);
        if (lock) {
            organization = organizations.lockById(organizationId).orElseThrow(this::notFound);
            verifyMember(actor, organization);
        }
        return organization;
    }

    /**
     * Every lender route needs the lender or admin realm role (SecurityConfig), so a member without either would get
     * 403 on all of them. The roles live in Keycloak only. An account without a Keycloak id, or one deleted in
     * Keycloak, cannot sign in and is refused like any other account that is not a lender.
     */
    private void requireLenderAccount(User candidate) {
        String keycloakUserId = candidate.getKeycloakUserId();
        if (keycloakUserId == null || keycloakUserId.isBlank()) throw notLenderAccount();
        Set<String> roles;
        try {
            roles = keycloakRoles.realmRoles(keycloakUserId);
        } catch (KeycloakRoleException e) {
            if (e.getStatusCode().isSameCodeAs(HttpStatus.CONFLICT)) throw notLenderAccount();
            log.warn("Lender role of user {} not checked: {}", candidate.getId(), e.getReason());
            throw KeycloakRoleException.unavailable(
                "The account's lender role cannot be checked right now; nobody was added. Try again later.");
        }
        if (!roles.contains(ApplicationRoles.LENDER) && !roles.contains(ApplicationRoles.ADMIN))
            throw notLenderAccount();
    }

    private static ResponseStatusException notLenderAccount() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This account is not a lender account.");
    }

    private void verifyMember(Long actor, LenderOrganization organization) {
        if (!organization.getOwnerUserId().equals(actor)
                && !memberships.existsByOrganizationIdAndUserId(organization.getId(), actor)) throw notFound();
    }

    private LenderOrganization requireOwner(Long actor, Long organizationId) {
        return requireOwner(actor, organizationId, true);
    }

    /** Membership changes lock the organization; reads such as the member lookup do not. */
    private LenderOrganization requireOwner(Long actor, Long organizationId, boolean lock) {
        LenderOrganization organization = requireAccess(actor, organizationId, lock);
        if (!organization.getOwnerUserId().equals(actor))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the organization owner may manage members");
        return organization;
    }

    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found");
    }

    private LenderOrganizationDTO dto(LenderOrganization value) {
        return new LenderOrganizationDTO(value.getId(), value.getName(), value.getOwnerUserId());
    }
}

