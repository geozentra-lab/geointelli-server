package com.geointelli.ai.property.service.service.impl;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.config.ApplicationRoles;
import com.geointelli.ai.property.service.dto.HeldRoleDTO;
import com.geointelli.ai.property.service.dto.RealtorLicenseExpiryRunDTO;
import com.geointelli.ai.property.service.dto.RoleGrantEventDTO;
import com.geointelli.ai.property.service.entity.RoleGrantAction;
import com.geointelli.ai.property.service.entity.RoleGrantEvent;
import com.geointelli.ai.property.service.entity.RoleGrantSource;
import com.geointelli.ai.property.service.entity.RoleRequestStatus;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;
import com.geointelli.ai.property.service.repository.RoleGrantEventRepository;
import com.geointelli.ai.property.service.repository.RoleRequestRepository;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.AccountNotificationService;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.KeycloakRoleService;
import com.geointelli.ai.property.service.service.RoleGrantService;

/**
 * Keycloak first, history second (SCRUM-204). {@link KeycloakRoleException} does not mark the caller's transaction
 * for rollback: it is thrown before anything is written, so a caller may catch it and keep its own changes (the
 * investor self-service request stays PENDING). Keycloak mapping calls are idempotent, so retrying a decision whose
 * database write failed after Keycloak accepted it is safe. A revocation also writes the user's account notice in the
 * same transaction. After a revocation is recorded the user's Keycloak sessions are ended; a failure there is logged
 * and never fails or undoes the revocation.
 */
@Slf4j
@Service
public class RoleGrantServiceImpl implements RoleGrantService {

    private final KeycloakRoleService keycloak;
    private final RoleGrantEventRepository events;
    private final RoleRequestRepository requests;
    private final UserRepository users;
    private final CurrentUserService currentUser;
    private final AccountNotificationService notices;
    private final TransactionTemplate perUser;

    public RoleGrantServiceImpl(KeycloakRoleService keycloak, RoleGrantEventRepository events,
                                RoleRequestRepository requests, UserRepository users, CurrentUserService currentUser,
                                AccountNotificationService notices, PlatformTransactionManager transactionManager) {
        this.keycloak = keycloak;
        this.events = events;
        this.requests = requests;
        this.users = users;
        this.currentUser = currentUser;
        this.notices = notices;
        this.perUser = new TransactionTemplate(transactionManager);
    }

    @Override
    @Transactional(noRollbackFor = KeycloakRoleException.class)
    public RoleGrantEvent grant(User user, String role, RoleGrantSource source, Long sourceId, String reason,
                                Long decidedByUserId) {
        keycloak.grantRealmRole(user.getKeycloakUserId(), role);
        return record(user, role, RoleGrantAction.GRANT, source, sourceId, reason, decidedByUserId);
    }

    @Override
    @Transactional(noRollbackFor = KeycloakRoleException.class)
    public RoleGrantEvent revoke(User user, String role, RoleGrantSource source, Long sourceId, String reason,
                                 Long decidedByUserId) {
        keycloak.revokeRealmRole(user.getKeycloakUserId(), role);
        RoleGrantEvent event = record(user, role, RoleGrantAction.REVOKE, source, sourceId, reason, decidedByUserId);
        // the user is told which role was removed and why, in the app and by email, once this transaction commits
        notices.recordRoleRevoked(event, user);
        endSessions(user, role);
        return event;
    }

    @Override
    @Transactional(readOnly = true)
    public List<RoleGrantEventDTO> history(Long userId) {
        requireUser(userId);
        List<RoleGrantEvent> rows = events.findByUserIdOrderByIdDesc(userId);
        // SCRUM-239: one query for the e-mails of every deciding admin in the history
        Map<Long, String> emails = EmailsByUserId.byId(users,
            rows.stream().map(RoleGrantEvent::getDecidedByUserId).toList());
        return rows.stream()
            .map(event -> toDTO(event, EmailsByUserId.of(emails, event.getDecidedByUserId())))
            .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<HeldRoleDTO> currentRoles(Long userId) {
        User user = requireUser(userId);
        Set<String> held = keycloak.realmRoles(user.getKeycloakUserId());
        List<RoleGrantEvent> newestFirst = events.findByUserIdOrderByIdDesc(userId);
        List<String> roles = KeycloakRoleService.MANAGED_ROLES.stream().filter(held::contains).sorted().toList();
        // the grant each held role came from; a role assigned in the Keycloak console has none
        Map<String, RoleGrantEvent> grants = new HashMap<>();
        roles.forEach(heldRole -> currentGrant(heldRole, newestFirst).ifPresent(grant -> grants.put(heldRole, grant)));
        // one query for the e-mails of the admins who approved those grants
        Map<Long, String> emails = EmailsByUserId.byId(users,
            grants.values().stream().map(RoleGrantEvent::getDecidedByUserId).toList());
        return roles.stream().map(heldRole -> toHeldRole(heldRole, grants.get(heldRole), emails)).toList();
    }

    @Override
    @Transactional
    public RoleGrantEventDTO revokeByAdmin(Long userId, String role, String reason) {
        String normalized = role == null ? null : role.trim().toLowerCase(Locale.ROOT);
        if (normalized == null || !KeycloakRoleService.MANAGED_ROLES.contains(normalized)) {
            throw new IllegalArgumentException("role must be investor, realtor or lender");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("reason is required");
        }
        User admin = currentUser.getCurrentUserEntity();
        Long adminId = admin.getId();
        User user = requireUser(userId);
        requireHeld(user, normalized);
        // the role request that gave the role, if it came from one (realtor roles come from a license)
        var approved = requests.findFirstByUserIdAndRequestedRoleAndStatusOrderByIdDesc(
            userId, normalized, RoleRequestStatus.APPROVED);
        RoleGrantEvent event = revoke(user, normalized, RoleGrantSource.ADMIN_REVOCATION,
            approved.map(r -> r.getId()).orElse(null), reason.trim(), adminId);
        approved.ifPresent(request -> {
            request.setStatus(RoleRequestStatus.REVOKED);
            requests.save(request);
        });
        // the deciding admin is the current user: their e-mail is already loaded
        return toDTO(event, admin.getEmail());
    }

    @Override
    public RealtorLicenseExpiryRunDTO revokeExpiredRealtorGrants() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        List<Long> candidates = events.findRealtorGrantsWithoutValidLicense(today);
        int revoked = 0;
        int failed = 0;
        for (Long userId : candidates) {
            try {
                perUser.executeWithoutResult(status -> {
                    User user = users.findById(userId).orElseThrow();
                    revoke(user, ApplicationRoles.REALTOR, RoleGrantSource.LICENSE_EXPIRY, null,
                        "No verified realtor license valid on " + today, null);
                });
                revoked++;
            } catch (RuntimeException e) {
                failed++;
                log.warn("Realtor role of user {} not revoked after license expiry: {}", userId,
                    e.getClass().getSimpleName());
            }
        }
        if (!candidates.isEmpty()) {
            log.info("Realtor license expiry on {}: {} candidates, {} revoked, {} failed", today, candidates.size(),
                revoked, failed);
        }
        return new RealtorLicenseExpiryRunDTO(today, candidates.size(), revoked, failed);
    }

    private RoleGrantEvent record(User user, String role, RoleGrantAction action, RoleGrantSource source,
                                  Long sourceId, String reason, Long decidedByUserId) {
        RoleGrantEvent event = new RoleGrantEvent();
        event.setUserId(user.getId());
        event.setRole(role);
        event.setAction(action);
        event.setSource(source);
        event.setSourceId(sourceId);
        event.setReason(reason);
        event.setDecidedByUserId(decidedByUserId);
        return events.save(event);
    }

    /**
     * Refuses to revoke a role the user does not hold. Held means GeoZentra's latest record of the role is a grant
     * (also when it was removed in the Keycloak console since, so the history ends with the revocation), or Keycloak
     * maps it to the user (assigned in the Keycloak console, no grant record). Keycloak is asked only without a grant.
     */
    private void requireHeld(User user, String role) {
        boolean granted = events.findFirstByUserIdAndRoleOrderByIdDesc(user.getId(), role)
            .map(event -> event.getAction() == RoleGrantAction.GRANT).orElse(false);
        if (!granted && !keycloak.realmRoles(user.getKeycloakUserId()).contains(role)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "The user does not hold the " + role + " role; nothing was changed");
        }
    }

    /** GeoZentra's latest record of the role when it is a grant; empty when there is none or it is a revocation. */
    private static Optional<RoleGrantEvent> currentGrant(String role, List<RoleGrantEvent> newestFirst) {
        return newestFirst.stream().filter(event -> role.equals(event.getRole())).findFirst()
            .filter(latest -> latest.getAction() == RoleGrantAction.GRANT);
    }

    /** The role with its grant and the e-mail of the approving admin, or as assigned in Keycloak without a grant. */
    private static HeldRoleDTO toHeldRole(String role, RoleGrantEvent grant, Map<Long, String> emails) {
        if (grant == null) {
            return new HeldRoleDTO(role, HeldRoleDTO.KEYCLOAK, null, null, null, null, null);
        }
        return new HeldRoleDTO(role, grant.getSource().name(), grant.getSourceId(), grant.getReason(),
            grant.getDecidedByUserId(), EmailsByUserId.of(emails, grant.getDecidedByUserId()), grant.getCreatedAt());
    }

    /**
     * Ends the user's Keycloak sessions after a revocation, so their refresh token is refused and the next sign-in
     * gives a token without the role. The role is already removed in Keycloak and recorded, so a failure here neither
     * fails nor undoes the revocation: it is logged, and the user keeps the session but still loses the role when the
     * current access token expires (a refreshed token never carries a removed role). Revoking again does not retry it:
     * the role is no longer held, so {@link #requireHeld} refuses with 409.
     */
    private void endSessions(User user, String role) {
        try {
            keycloak.logoutUserSessions(user.getKeycloakUserId());
        } catch (RuntimeException e) {
            log.warn("Role {} of user {} revoked, but their Keycloak sessions were not ended: {}", role, user.getId(),
                e instanceof ResponseStatusException status ? status.getReason() : e.getClass().getSimpleName());
        }
    }

    private User requireUser(Long userId) {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("userId must be a positive number");
        }
        return users.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User " + userId + " not found"));
    }

    static RoleGrantEventDTO toDTO(RoleGrantEvent event, String decidedByEmail) {
        return new RoleGrantEventDTO(event.getId(), event.getUserId(), event.getRole(), event.getAction(),
            event.getSource(), event.getSourceId(), event.getReason(), event.getDecidedByUserId(), decidedByEmail,
            event.getCreatedAt());
    }
}
