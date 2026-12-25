package com.geointelli.ai.property.service.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.dto.HeldRoleDTO;
import com.geointelli.ai.property.service.dto.RoleGrantEventDTO;
import com.geointelli.ai.property.service.entity.RoleGrantAction;
import com.geointelli.ai.property.service.entity.RoleGrantSource;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;
import com.geointelli.ai.property.service.service.RoleGrantService;

/** Response shapes and error answers of the admin role routes; the admin rule is in SecurityPolicyTest. */
@WebMvcTest(AdminRoleGrantController.class)
@AutoConfigureMockMvc(addFilters = false)
class AdminRoleGrantControllerTest {

    private static final String ROLES_URL = "/api/admin/users/{userId}/roles";
    private static final String REVOKE_URL = "/api/admin/users/{userId}/roles/{role}/revoke";

    @Autowired
    MockMvc mockMvc;

    @MockBean
    RoleGrantService roleGrants;

    @Test
    @DisplayName("Current roles: each role with its source; the grant fields are null for a role assigned in Keycloak")
    void currentRoles() throws Exception {
        when(roleGrants.currentRoles(96L)).thenReturn(List.of(
            new HeldRoleDTO("investor", "ROLE_REQUEST", 12L, "NMLS checked", 1L, "admin@test.invalid",
                Instant.parse("2026-11-25T10:00:00Z")),
            new HeldRoleDTO("lender", HeldRoleDTO.KEYCLOAK, null, null, null, null, null)));

        mockMvc.perform(get(ROLES_URL, 96))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].role").value("investor"))
            .andExpect(jsonPath("$[0].source").value("ROLE_REQUEST"))
            .andExpect(jsonPath("$[0].sourceId").value(12))
            .andExpect(jsonPath("$[0].reason").value("NMLS checked"))
            .andExpect(jsonPath("$[0].grantedByUserId").value(1))
            .andExpect(jsonPath("$[0].grantedByEmail").value("admin@test.invalid"))
            .andExpect(jsonPath("$[0].grantedAt").value("2026-11-25T10:00:00Z"))
            .andExpect(jsonPath("$[1].role").value("lender"))
            .andExpect(jsonPath("$[1].source").value("KEYCLOAK"))
            .andExpect(jsonPath("$[1].sourceId").value(nullValue()))
            .andExpect(jsonPath("$[1].reason").value(nullValue()))
            .andExpect(jsonPath("$[1].grantedByUserId").value(nullValue()))
            .andExpect(jsonPath("$[1].grantedByEmail").value(nullValue()))
            .andExpect(jsonPath("$[1].grantedAt").value(nullValue()));
    }

    @Test
    @DisplayName("Current roles: an empty array when the user holds none of the managed roles")
    void noCurrentRoles() throws Exception {
        when(roleGrants.currentRoles(96L)).thenReturn(List.of());

        mockMvc.perform(get(ROLES_URL, 96))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("Current roles: 503 with the reason when Keycloak cannot be reached")
    void currentRolesKeycloakUnreachable() throws Exception {
        when(roleGrants.currentRoles(96L)).thenThrow(
            KeycloakRoleException.unavailable("Keycloak could not be reached; the user's roles are unknown"));

        mockMvc.perform(get(ROLES_URL, 96))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.status").value(503))
            .andExpect(jsonPath("$.message").value("Keycloak could not be reached; the user's roles are unknown"));
    }

    @Test
    @DisplayName("Current roles: 404 for an unknown user")
    void currentRolesUnknownUser() throws Exception {
        when(roleGrants.currentRoles(999L))
            .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "User 999 not found"));

        mockMvc.perform(get(ROLES_URL, 999))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.message").value("User 999 not found"));
    }

    @Test
    @DisplayName("Revoke of a role assigned in Keycloak answers the recorded revocation")
    void revokeKeycloakOnlyRole() throws Exception {
        when(roleGrants.revokeByAdmin(96L, "lender", "Assigned by mistake")).thenReturn(new RoleGrantEventDTO(31L,
            96L, "lender", RoleGrantAction.REVOKE, RoleGrantSource.ADMIN_REVOCATION, null, "Assigned by mistake", 1L,
            "admin@test.invalid", Instant.parse("2026-12-20T09:00:00Z")));

        mockMvc.perform(post(REVOKE_URL, 96, "lender").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Assigned by mistake\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.role").value("lender"))
            .andExpect(jsonPath("$.action").value("REVOKE"))
            .andExpect(jsonPath("$.source").value("ADMIN_REVOCATION"))
            .andExpect(jsonPath("$.decidedByUserId").value(1))
            .andExpect(jsonPath("$.decidedByEmail").value("admin@test.invalid"));
    }

    @Test
    @DisplayName("Revoke of a role the user does not hold is 409 with the reason")
    void revokeRoleNotHeld() throws Exception {
        when(roleGrants.revokeByAdmin(96L, "realtor", "x")).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT,
            "The user does not hold the realtor role; nothing was changed"));

        mockMvc.perform(post(REVOKE_URL, 96, "realtor").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"x\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.message").value("The user does not hold the realtor role; nothing was changed"));
    }
}
