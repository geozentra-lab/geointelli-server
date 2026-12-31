package com.geointelli.ai.property.service.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.Customizer;
import jakarta.servlet.DispatcherType;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;

/**
 * SCRUM-94 route matrix. Valid JWTs inherit baseline user access. Realm roles
 * grant
 * investment, realtor CRM, lender and admin features; private services retain
 * their ownership checks. Subscription restrictions are not configured.
 * SCRUM-212: requests without a token may use the guest reads listed in {@link #GUEST_READS} and
 * {@link #GUEST_READ_ONLY_POSTS}; everything personal still needs a valid token (docs/guest-access.md).
 */
@Configuration
@EnableWebSecurity
@OpenAPIDefinition(security = @SecurityRequirement(name = "bearerAuth"))
@SecurityScheme(name = "bearerAuth", type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
public class SecurityConfig {

    /**
     * SCRUM-212 guest reads (GET): shared property, map, location, market and evidence data. None of them resolves
     * or creates the current user; the favorite flag answers false for a guest (see docs/guest-access.md).
     */
    static final String[] GUEST_READS = {
            "/api/properties/search", "/api/properties/search/metadata", "/api/properties/*",
            "/api/properties/id/*", "/api/properties/id/*/children", "/api/properties/id/*/extra-features",
            "/api/properties/id/*/valuation", "/api/properties/id/*/valuations", "/api/properties/id/*/forecast",
            "/api/properties/id/*/price-divergence", "/api/properties/id/*/comparables",
            "/api/properties/id/*/comparables/candidates", "/api/properties/id/*/location-intelligence",
            "/api/properties/id/*/location-intelligence/schools", "/api/properties/id/*/location-intelligence/transport",
            "/api/properties/id/*/location-intelligence/risk", "/api/properties/id/*/location-intelligence/crime",
            "/api/properties/*/favorite",
            "/api/images/property/*", "/api/predictions/bypropertyid",
            "/api/addresses/search", "/api/addresses/suggest", "/api/parcels", "/api/parcels/byfolio",
            "/api/locations/states", "/api/locations/states/boundaries", "/api/locations/counties",
            "/api/locations/counties/boundaries", "/api/locations/counties/crime-scores",
            "/api/locations/counties/*/crime-score",
            "/api/map/layers", "/api/map/layers/*/features", "/api/map/heatmap", "/api/search/suggest",
            "/api/market-evidence", "/api/market-statistics/area-summary", "/api/market-statistics/inventory-demand",
            "/api/economic-indicators", "/api/economic-indicators/*/observations", "/api/rent-evidence" };

    /**
     * SCRUM-212 read-only POSTs open to guests: they only compute or look up and return, and persist nothing (the
     * request body carries the inputs or the property IDs).
     */
    static final String[] GUEST_READ_ONLY_POSTS = {
            "/api/properties/compare", "/api/calculations/mortgage", "/api/calculations/affordability",
            "/api/property-school-analysis/bulk", "/api/property-transportation-analysis/bulk",
            "/api/predictions/bulk" };

    @Bean
    SecurityFilterChain resourceServerSecurityFilterChain(
            HttpSecurity http,
            Converter<Jwt, AbstractAuthenticationToken> authenticationConverter) throws Exception {
        http.oauth2ResourceServer(resourceServer -> {
            resourceServer.jwt(jwtDecoder -> {
                jwtDecoder.jwtAuthenticationConverter(authenticationConverter);
            });
        });

        http.sessionManagement(sessions -> {
            sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS);
        }).csrf(csrf -> {
            csrf.disable();
        });

        // Uses the existing CorsConfig, including PATCH preflights, before
        // authentication.
        http.cors(Customizer.withDefaults());

        http.authorizeHttpRequests(requests -> {
            // Preserve the original status on internal servlet error dispatches.
            requests.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
            requests.requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**",
                    "/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness").permitAll();

            // Operational routes must precede the general property-read rules.
            requests.requestMatchers("/api/admin/**", "/api/ingestion/**", "/api/images/import/**",
                    "/api/properties/images/backfill/**").hasRole(ApplicationRoles.ADMIN);
            requests.requestMatchers(HttpMethod.POST,
                    "/api/property-school-analysis/assign",
                    "/api/property-school-analysis/calculate-all",
                    "/api/property-school-analysis/*/calculate-property-score",
                    "/api/property-transportation-analysis/calculate-all",
                    "/api/property-transportation-analysis/*/calculate-property-score")
                    .hasRole(ApplicationRoles.ADMIN);

            // SCRUM-251: a realtor's own service ZIPs; admins have none.
            requests.requestMatchers("/api/realtors/me/**").hasRole(ApplicationRoles.REALTOR);
            requests.requestMatchers("/api/clients/**", "/api/leads/**", "/api/tasks/**", "/api/transactions/**",
                    "/api/crm/**", "/api/dashboards/realtor/**")
                    .hasAnyRole(ApplicationRoles.REALTOR, ApplicationRoles.ADMIN);
            requests.requestMatchers("/api/lender/**", "/api/dashboards/lender/**")
                    .hasAnyRole(ApplicationRoles.LENDER, ApplicationRoles.ADMIN);
            requests.requestMatchers("/api/portfolios/**", "/api/scenarios/**", "/api/dashboards/investor/**",
                    "/api/opportunities", "/api/properties/id/*/opportunity-score", "/api/calculations/investment")
                    .hasAnyRole(ApplicationRoles.INVESTOR, ApplicationRoles.ADMIN);

            // Every authenticated persona inherits normal-user features; no explicit user
            // role is needed.
            requests.requestMatchers("/api/users/me/**", "/api/saved-searches/**", "/api/alerts/**",
                    "/api/contact-requests/**", "/api/recommendations/**", "/api/dashboards/user/**")
                    .authenticated();
            // Personal or outbound property routes that share a shape with the guest reads below (a folio
            // "favorites" would otherwise match /api/properties/*); they must precede them.
            requests.requestMatchers(HttpMethod.GET, "/api/properties/favorites", "/api/properties/external/*")
                    .authenticated();

            // SCRUM-212: guests (no Authorization header) use the general discovery and analysis reads. A supplied
            // bearer token is still validated: an invalid or expired one gets 401 here too. Every route is listed
            // with its method; no route group holding personal or operational endpoints is opened.
            requests.requestMatchers(HttpMethod.GET, GUEST_READS).permitAll();
            requests.requestMatchers(HttpMethod.POST, GUEST_READ_ONLY_POSTS).permitAll();

            requests.requestMatchers(HttpMethod.GET, "/api/properties/**", "/api/addresses/**", "/api/parcels/**",
                    "/api/locations/**", "/api/map/**", "/api/images/property/*", "/api/predictions/bypropertyid",
                    "/api/market-evidence", "/api/economic-indicators", "/api/economic-indicators/**",
                    "/api/market-statistics/**", "/api/markets/*/summary", "/api/search/**")
                    .authenticated();
            requests.requestMatchers(HttpMethod.POST, "/api/properties/*/favorite", "/api/properties/compare",
                    "/api/calculations/mortgage", "/api/calculations/affordability",
                    "/api/property-school-analysis/bulk", "/api/property-transportation-analysis/bulk",
                    "/api/predictions/bulk")
                    .authenticated();
            requests.requestMatchers(HttpMethod.DELETE, "/api/properties/*/favorite").authenticated();
            // SCRUM-132: rent evidence reads need any signed-in account; its import is under /api/admin/**
            requests.requestMatchers(HttpMethod.GET, "/api/rent-evidence").authenticated();
            requests.anyRequest().denyAll();
        });

        return http.build();
    }

    @Bean
    JwtAuthenticationConverter authenticationConverter(AuthoritiesConverter authoritiesConverter) {
        var authenticationConverter = new JwtAuthenticationConverter();
        authenticationConverter.setJwtGrantedAuthoritiesConverter(jwt -> {
            if (jwt.getSubject() == null || jwt.getSubject().isBlank())
                throw new InvalidBearerTokenException("The bearer token must identify a user");
            return authoritiesConverter.convert(jwt.getClaims());
        });
        return authenticationConverter;
    }
}
