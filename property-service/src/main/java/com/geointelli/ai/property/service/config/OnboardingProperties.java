package com.geointelli.ai.property.service.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Onboarding rules of SCRUM-204. {@code selfServiceRoles} lists the realm roles granted as soon as the user requests
 * them, without an admin. Empty by default: every investor and lender request waits for a GeoZentra admin's approval
 * (product decision of 2026-11-25). Listing investor or lender grants it at once, but only to a token whose
 * {@code email_verified} claim is true; any other request for it still waits for an admin. Realtor is never
 * self-service: it needs an approved license.
 *
 * <p>An empty or blank value ({@code ONBOARDING_SELF_SERVICE_ROLES=}), or one made only of commas and spaces, binds to
 * no role. The effective list is logged at startup.
 */
@Slf4j
@Component
@ConfigurationProperties(prefix = "onboarding")
@Getter
@Setter
public class OnboardingProperties {

    private static final Set<String> ALLOWED = Set.of(ApplicationRoles.INVESTOR, ApplicationRoles.LENDER);

    private List<String> selfServiceRoles = new ArrayList<>();

    /** Normalises the list, skips blank entries and refuses realtor, admin or unknown roles at startup. */
    @PostConstruct
    public void validate() {
        List<String> normalized = new ArrayList<>();
        for (String role : selfServiceRoles == null ? List.<String>of() : selfServiceRoles) {
            if (role == null || role.isBlank()) {
                continue;
            }
            String value = role.trim().toLowerCase(Locale.ROOT);
            if (!ALLOWED.contains(value)) {
                throw new IllegalStateException("onboarding.self-service-roles accepts only investor and lender, not '"
                    + role + "'");
            }
            normalized.add(value);
        }
        selfServiceRoles = normalized;
        if (normalized.isEmpty()) {
            log.info("Onboarding self-service roles: none; every investor and lender request waits for an admin");
        } else {
            log.info("Onboarding self-service roles: {}; granted at once only to a verified e-mail", normalized);
        }
    }

    /** Whether this realm role is granted at once on request (the caller also needs a verified e-mail). */
    public boolean isSelfService(String role) {
        return selfServiceRoles != null && selfServiceRoles.contains(role);
    }
}
