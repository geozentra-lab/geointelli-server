package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import com.geointelli.ai.property.service.config.KeycloakRoleAdminProperties;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;

/** Keycloak Admin REST calls of SCRUM-204 against a mocked Keycloak. */
class KeycloakRoleServiceImplTest {

    private static final String ISSUER = "http://kc.test:8090/realms/geozentra";
    private static final String TOKEN_URL = "http://kc.test:8090/realms/geozentra/protocol/openid-connect/token";
    private static final String ROLE_URL = "http://kc.test:8090/admin/realms/geozentra/roles/lender";
    private static final String MAPPING_URL = "http://kc.test:8090/admin/realms/geozentra/users/kc-123/role-mappings/realm";
    private static final String ROLE_JSON = "{\"id\":\"role-uuid\",\"name\":\"lender\",\"composite\":false}";
    private static final String LOGOUT_URL = "http://kc.test:8090/admin/realms/geozentra/users/kc-123/logout";

    private KeycloakRoleAdminProperties properties;
    private MockRestServiceServer server;
    private KeycloakRoleServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new KeycloakRoleAdminProperties();
        properties.setEnabled(true);
        properties.setClientId("geozentra-role-admin");
        properties.setClientSecret("s3cret");
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        service = new KeycloakRoleServiceImpl(properties, builder.build(), ISSUER);
    }

    private void expectToken(String token) {
        server.expect(once(), requestTo(TOKEN_URL)).andExpect(method(HttpMethod.POST))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
            .andExpect(content().formDataContains(java.util.Map.of("grant_type", "client_credentials",
                "client_id", "geozentra-role-admin", "client_secret", "s3cret")))
            .andRespond(withSuccess("{\"access_token\":\"" + token + "\",\"expires_in\":300}",
                MediaType.APPLICATION_JSON));
    }

    private void expectRole(String token) {
        server.expect(once(), requestTo(ROLE_URL)).andExpect(method(HttpMethod.GET))
            .andExpect(header("Authorization", "Bearer " + token))
            .andRespond(withSuccess(ROLE_JSON, MediaType.APPLICATION_JSON));
    }

    @Test
    @DisplayName("Realm roles: GET of the user's realm mappings with the token; every mapped role name is returned")
    void realmRolesReadsMappings() {
        expectToken("t1");
        server.expect(once(), requestTo(MAPPING_URL)).andExpect(method(HttpMethod.GET))
            .andExpect(header("Authorization", "Bearer t1"))
            .andRespond(withSuccess("[" + ROLE_JSON + ",{\"id\":\"d\",\"name\":\"default-roles-geozentra\","
                + "\"composite\":true},{\"id\":\"o\",\"name\":\"offline_access\",\"composite\":false}]",
                MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(MAPPING_URL)).andExpect(header("Authorization", "Bearer t1"))
            .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        assertThat(service.realmRoles("kc-123"))
            .containsExactlyInAnyOrder("lender", "default-roles-geozentra", "offline_access");
        assertThat(service.realmRoles("kc-123")).isEmpty();

        server.verify();
    }

    @Test
    @DisplayName("Realm roles: a user missing in Keycloak is 409; missing view-users (403) is 503, never the secret")
    void realmRolesRefused() {
        expectToken("t1");
        server.expect(once(), requestTo(MAPPING_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(once(), requestTo(MAPPING_URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> service.realmRoles("kc-123"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(e.getReason()).contains("no longer exists");
            });
        assertThatThrownBy(() -> service.realmRoles("kc-123"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(e.getReason()).contains("view-users").doesNotContain("s3cret");
            });
        server.verify();
    }

    @Test
    @DisplayName("Realm roles with Keycloak unreachable are 503")
    void realmRolesUnreachable() {
        expectToken("t1");
        server.expect(once(), requestTo(MAPPING_URL)).andRespond(withException(new IOException("connection refused")));

        assertThatThrownBy(() -> service.realmRoles("kc-123"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(e.getReason()).contains("could not be reached");
            });
        server.verify();
    }

    @Test
    @DisplayName("Realm roles need a Keycloak id and role management on; Keycloak is not called otherwise")
    void realmRolesPreconditions() {
        assertThatThrownBy(() -> service.realmRoles(" ")).isInstanceOf(IllegalArgumentException.class);
        properties.setEnabled(false);

        assertThatThrownBy(() -> service.realmRoles("kc-123"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(e.getReason()).contains("not enabled");
            });
        server.verify();
    }

    @Test
    @DisplayName("Grant: client-credentials token, role lookup, then POST of the role to the user's realm mappings")
    void grantPostsRoleMapping() {
        expectToken("t1");
        expectRole("t1");
        server.expect(once(), requestTo(MAPPING_URL)).andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer t1"))
            .andExpect(content().json("[" + ROLE_JSON + "]"))
            .andRespond(withNoContent());

        service.grantRealmRole("kc-123", "lender");

        server.verify();
    }

    @Test
    @DisplayName("Revoke: DELETE of the same mapping; the token is reused while valid")
    void revokeDeletesRoleMappingAndReusesToken() {
        expectToken("t1");
        expectRole("t1");
        server.expect(once(), requestTo(MAPPING_URL)).andExpect(method(HttpMethod.POST)).andRespond(withNoContent());
        expectRole("t1");
        server.expect(once(), requestTo(MAPPING_URL)).andExpect(method(HttpMethod.DELETE))
            .andExpect(content().json("[" + ROLE_JSON + "]"))
            .andRespond(withNoContent());

        service.grantRealmRole("kc-123", "lender");
        service.revokeRealmRole("kc-123", "lender");

        server.verify();
    }

    @Test
    @DisplayName("A token Keycloak no longer accepts (401) is renewed once and the call retried")
    void rejectedTokenIsRenewedOnce() {
        expectToken("old");
        server.expect(once(), requestTo(ROLE_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        expectToken("new");
        expectRole("new");
        server.expect(once(), requestTo(MAPPING_URL)).andExpect(header("Authorization", "Bearer new"))
            .andRespond(withNoContent());

        service.grantRealmRole("kc-123", "lender");

        server.verify();
    }

    @Test
    @DisplayName("Disabled role management answers 503 without calling Keycloak")
    void disabledIsUnavailable() {
        properties.setEnabled(false);

        assertThatThrownBy(() -> service.grantRealmRole("kc-123", "lender"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(e.getReason()).contains("not enabled");
            });
        server.verify();
    }

    @Test
    @DisplayName("Missing client secret answers 503 without calling Keycloak")
    void missingSecretIsUnavailable() {
        properties.setClientSecret(" ");

        assertThatThrownBy(() -> service.grantRealmRole("kc-123", "lender"))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                e -> assertThat(e.getReason()).contains("not configured"));
        server.verify();
    }

    @Test
    @DisplayName("admin and unknown roles are never managed by the application")
    void onlyManagedRoles() {
        assertThatThrownBy(() -> service.grantRealmRole("kc-123", "admin"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.revokeRealmRole("kc-123", "superuser"))
            .isInstanceOf(IllegalArgumentException.class);
        server.verify();
    }

    @Test
    @DisplayName("A user missing in Keycloak is 409")
    void userNotFound() {
        expectToken("t1");
        expectRole("t1");
        server.expect(once(), requestTo(MAPPING_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> service.grantRealmRole("kc-123", "lender"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(e.getReason()).contains("no longer exists");
            });
        server.verify();
    }

    @Test
    @DisplayName("A realm role missing in Keycloak is 503 asking to create it; the mapping is not called")
    void roleNotFound() {
        expectToken("t1");
        server.expect(once(), requestTo(ROLE_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> service.grantRealmRole("kc-123", "lender"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(e.getReason()).contains("does not exist in Keycloak");
            });
        server.verify();
    }

    @Test
    @DisplayName("Missing realm-management permissions (403) are 503 naming the roles, never the secret")
    void missingPermissions() {
        expectToken("t1");
        expectRole("t1");
        server.expect(once(), requestTo(MAPPING_URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> service.grantRealmRole("kc-123", "lender"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(e.getReason()).contains("manage-users").doesNotContain("s3cret");
            });
        server.verify();
    }

    @Test
    @DisplayName("Unreachable Keycloak is 503")
    void unreachable() {
        expectToken("t1");
        server.expect(once(), requestTo(ROLE_URL)).andRespond(withException(new IOException("connection refused")));

        assertThatThrownBy(() -> service.grantRealmRole("kc-123", "lender"))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                e -> assertThat(e.getReason()).contains("could not be reached"));
        server.verify();
    }

    @Test
    @DisplayName("Wrong client credentials are 503 and nothing else is called")
    void wrongCredentials() {
        server.expect(once(), requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> service.grantRealmRole("kc-123", "lender"))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                e -> assertThat(e.getReason()).contains("check its id and secret").doesNotContain("s3cret"));
        server.verify();
    }

    @Test
    @DisplayName("Logout: POST without body to the user's logout endpoint, with the token of the revocation")
    void logoutPostsToUserLogoutWithRoleManagementToken() {
        expectToken("t1");
        expectRole("t1");
        server.expect(once(), requestTo(MAPPING_URL)).andExpect(method(HttpMethod.DELETE)).andRespond(withNoContent());
        server.expect(once(), requestTo(LOGOUT_URL)).andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer t1"))
            .andExpect(content().string(""))
            .andRespond(withNoContent());

        service.revokeRealmRole("kc-123", "lender");
        service.logoutUserSessions("kc-123");

        server.verify();
    }

    @Test
    @DisplayName("Logout with a token Keycloak no longer accepts (401) renews it once and retries")
    void logoutRenewsRejectedToken() {
        expectToken("old");
        server.expect(once(), requestTo(LOGOUT_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        expectToken("new");
        server.expect(once(), requestTo(LOGOUT_URL)).andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer new"))
            .andRespond(withNoContent());

        service.logoutUserSessions("kc-123");

        server.verify();
    }

    @Test
    @DisplayName("Logout of a user missing in Keycloak is 409")
    void logoutUserNotFound() {
        expectToken("t1");
        server.expect(once(), requestTo(LOGOUT_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> service.logoutUserSessions("kc-123"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(e.getReason()).contains("no longer exists");
            });
        server.verify();
    }

    @Test
    @DisplayName("Logout refused (403) is 503 naming manage-users, never the secret or a token")
    void logoutMissingPermission() {
        expectToken("t1");
        server.expect(once(), requestTo(LOGOUT_URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> service.logoutUserSessions("kc-123"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(e.getReason()).contains("manage-users").doesNotContain("s3cret").doesNotContain("t1");
            });
        server.verify();
    }

    @Test
    @DisplayName("Logout with Keycloak unreachable or answering 500 is 503")
    void logoutUnreachableOrServerError() {
        expectToken("t1");
        server.expect(once(), requestTo(LOGOUT_URL)).andRespond(withException(new IOException("connection refused")));
        server.expect(once(), requestTo(LOGOUT_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> service.logoutUserSessions("kc-123"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(e.getReason()).contains("could not be reached");
            });
        assertThatThrownBy(() -> service.logoutUserSessions("kc-123"))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                e -> assertThat(e.getReason()).contains("HTTP 500"));
        server.verify();
    }

    @Test
    @DisplayName("Logout without a Keycloak id or with role management off calls nothing")
    void logoutNeedsIdAndRoleManagement() {
        assertThatThrownBy(() -> service.logoutUserSessions(" ")).isInstanceOf(IllegalArgumentException.class);
        properties.setEnabled(false);
        assertThatThrownBy(() -> service.logoutUserSessions("kc-123"))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        server.verify();
    }

    @Test
    @DisplayName("Server URL and realm come from the issuer URI unless set explicitly")
    void issuerSplit() {
        assertThat(KeycloakRoleServiceImpl.splitIssuer("http://host:8090/realms/geozentra/"))
            .containsExactly("http://host:8090", "geozentra");
        assertThat(KeycloakRoleServiceImpl.splitIssuer("")).containsExactly(null, null);
        assertThat(KeycloakRoleServiceImpl.splitIssuer("http://host/no-realm")).containsExactly(null, null);
    }

    private static final String ADMINS_URL =
        "http://kc.test:8090/admin/realms/geozentra/roles/admin/users?briefRepresentation=true&first=";

    @Test
    @DisplayName("Users with a role: brief GET of the role's members; disabled users and repeats are left out")
    void usersWithRealmRoleReadsMembers() {
        expectToken("t1");
        server.expect(once(), requestTo(ADMINS_URL + "0&max=100")).andExpect(method(HttpMethod.GET))
            .andExpect(header("Authorization", "Bearer t1"))
            .andRespond(withSuccess("[{\"id\":\"kc-a\",\"username\":\"a\",\"enabled\":true},"
                + "{\"id\":\"kc-b\",\"username\":\"b\",\"enabled\":false},"
                + "{\"id\":\"kc-c\",\"username\":\"c\"},{\"id\":\"kc-a\",\"enabled\":true},{\"username\":\"x\"}]",
                MediaType.APPLICATION_JSON));

        assertThat(service.usersWithRealmRole(" admin ")).containsExactly("kc-a", "kc-c");
        server.verify();
    }

    @Test
    @DisplayName("Users with a role are read page by page until a page is not full")
    void usersWithRealmRolePages() {
        expectToken("t1");
        StringBuilder full = new StringBuilder("[");
        for (int index = 0; index < KeycloakRoleServiceImpl.ROLE_MEMBERS_PAGE; index++) {
            full.append(index == 0 ? "" : ",").append("{\"id\":\"kc-").append(index).append("\",\"enabled\":true}");
        }
        full.append(']');
        server.expect(once(), requestTo(ADMINS_URL + "0&max=100"))
            .andRespond(withSuccess(full.toString(), MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(ADMINS_URL + "100&max=100"))
            .andRespond(withSuccess("[{\"id\":\"kc-last\",\"enabled\":true}]", MediaType.APPLICATION_JSON));

        var ids = service.usersWithRealmRole("admin");

        assertThat(ids).hasSize(KeycloakRoleServiceImpl.ROLE_MEMBERS_PAGE + 1).endsWith("kc-last");
        server.verify();
    }

    @Test
    @DisplayName("Users with a role: an unknown role or a refused lookup is 503; unreachable Keycloak too")
    void usersWithRealmRoleRefused() {
        expectToken("t1");
        server.expect(once(), requestTo(ADMINS_URL + "0&max=100")).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(once(), requestTo(ADMINS_URL + "0&max=100")).andRespond(withStatus(HttpStatus.FORBIDDEN));
        server.expect(once(), requestTo(ADMINS_URL + "0&max=100"))
            .andRespond(withException(new IOException("connection refused")));

        assertThatThrownBy(() -> service.usersWithRealmRole("admin"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(e.getReason()).contains("does not exist");
            });
        assertThatThrownBy(() -> service.usersWithRealmRole("admin"))
            .isInstanceOfSatisfying(KeycloakRoleException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(e.getReason()).contains("view-users").doesNotContain("s3cret");
            });
        assertThatThrownBy(() -> service.usersWithRealmRole("admin"))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                e -> assertThat(e.getReason()).contains("could not be reached"));
        server.verify();
    }

    @Test
    @DisplayName("Users with a role need a role name and role management on; Keycloak is not called otherwise")
    void usersWithRealmRolePreconditions() {
        assertThatThrownBy(() -> service.usersWithRealmRole(" ")).isInstanceOf(IllegalArgumentException.class);
        properties.setEnabled(false);

        assertThatThrownBy(() -> service.usersWithRealmRole("admin"))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                e -> assertThat(e.getReason()).contains("not enabled"));
        server.verify();
    }
}
