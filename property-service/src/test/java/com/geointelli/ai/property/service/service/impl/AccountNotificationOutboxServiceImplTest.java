package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.geointelli.ai.property.service.config.RealtorLicenseNotificationProperties;
import com.geointelli.ai.property.service.entity.AccountNotificationOutbox;
import com.geointelli.ai.property.service.entity.AccountNotificationOutbox.Audience;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;
import com.geointelli.ai.property.service.repository.AccountNotificationOutboxRepository;
import com.geointelli.ai.property.service.service.KeycloakRoleService;
import com.geointelli.ai.property.service.service.RealtorLicenseEventPublisher;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Publishing of the account notices: as written to one user, or one copy per admin, and the retries. */
class AccountNotificationOutboxServiceImplTest {
    private static final String TEMPLATE = "{\"eventId\":\"role-request-pending:50\",\"source\":\"property-service\","
        + "\"eventVersion\":1,\"eventType\":\"ROLE_REQUEST_PENDING\",\"userId\":null,\"alertRuleId\":null,"
        + "\"savedSearchId\":null,\"propertyId\":null,\"sourceChangeId\":\"role-request:50\","
        + "\"occurredAt\":\"2026-12-20T09:15:30Z\",\"payload\":{\"roleRequestId\":50,\"role\":\"lender\"}}";

    private final AccountNotificationOutboxRepository outbox = mock(AccountNotificationOutboxRepository.class);
    private final RealtorLicenseEventPublisher publisher = mock(RealtorLicenseEventPublisher.class);
    private final KeycloakRoleService keycloak = mock(KeycloakRoleService.class);
    private final RealtorLicenseNotificationProperties settings = new RealtorLicenseNotificationProperties();
    private final JsonMapper json = JsonMapper.builder().build();
    private final AccountNotificationOutboxServiceImpl service =
        new AccountNotificationOutboxServiceImpl(outbox, publisher, settings, keycloak, json);

    @BeforeEach
    void setUp() {
        settings.setPublisherEnabled(true);
    }

    private AccountNotificationOutbox due(Audience audience) {
        AccountNotificationOutbox row = new AccountNotificationOutbox();
        row.setId(1L);
        row.setAudience(audience);
        if (audience == Audience.USER) {
            row.setEventId("role-revoked:90");
            row.setEventType("ROLE_REVOKED");
            row.setRecipientKeycloakId("kc-user");
            row.setEventJson("{\"eventId\":\"role-revoked:90\",\"userId\":\"kc-user\"}");
        } else {
            row.setEventId("role-request-pending:50");
            row.setEventType("ROLE_REQUEST_PENDING");
            row.setEventJson(TEMPLATE);
        }
        row.setNextAttemptAt(Instant.now());
        row.setCreatedAt(Instant.now());
        when(outbox.lockNext(any())).thenReturn(Optional.of(row));
        return row;
    }

    @Test
    @DisplayName("A notice to one user is sent as written, with its type, then marked SENT")
    void userNotice() throws Exception {
        AccountNotificationOutbox row = due(Audience.USER);

        assertThat(service.processNext()).isTrue();

        verify(publisher).publish("role-revoked:90", "ROLE_REVOKED", row.getEventJson());
        verifyNoInteractions(keycloak);
        assertThat(row.getStatus()).isEqualTo("SENT");
        assertThat(row.getSentAt()).isNotNull();
        assertThat(row.getLastErrorCode()).isNull();
    }

    @Test
    @DisplayName("A notice to the admins is sent once per admin, each copy addressed to them with its own event ID")
    void adminNotice() throws Exception {
        AccountNotificationOutbox row = due(Audience.ADMINS);
        when(keycloak.usersWithRealmRole("admin")).thenReturn(List.of("kc-admin-1", "kc-admin-2"));

        assertThat(service.processNext()).isTrue();

        ArgumentCaptor<String> ids = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> bodies = ArgumentCaptor.forClass(String.class);
        verify(publisher, times(2)).publish(ids.capture(), eq("ROLE_REQUEST_PENDING"), bodies.capture());
        assertThat(ids.getAllValues())
            .containsExactly("role-request-pending:50:kc-admin-1", "role-request-pending:50:kc-admin-2");
        JsonNode template = json.readTree(TEMPLATE);
        for (int index = 0; index < 2; index++) {
            JsonNode copy = json.readTree(bodies.getAllValues().get(index));
            assertThat(copy.path("eventId").asText()).isEqualTo(ids.getAllValues().get(index));
            assertThat(copy.path("userId").asText()).isEqualTo("kc-admin-" + (index + 1));
            assertThat(copy.path("payload")).isEqualTo(template.path("payload"));
            assertThat(copy.path("sourceChangeId")).isEqualTo(template.path("sourceChangeId"));
            assertThat(copy.path("occurredAt")).isEqualTo(template.path("occurredAt"));
        }
        assertThat(row.getStatus()).isEqualTo("SENT");
        // the outbox row itself keeps the template
        assertThat(row.getEventJson()).isEqualTo(TEMPLATE);
    }

    @Test
    @DisplayName("Without any admin the notice is SENT with NO_ADMINS, nothing published")
    void noAdmins() throws Exception {
        AccountNotificationOutbox row = due(Audience.ADMINS);
        when(keycloak.usersWithRealmRole("admin")).thenReturn(List.of());

        assertThat(service.processNext()).isTrue();

        verify(publisher, never()).publish(anyString(), anyString(), anyString());
        assertThat(row.getStatus()).isEqualTo("SENT");
        assertThat(row.getLastErrorCode()).isEqualTo("NO_ADMINS");
    }

    @Test
    @DisplayName("When Keycloak cannot list the admins the notice is retried later, nothing published")
    void adminLookupFails() throws Exception {
        AccountNotificationOutbox row = due(Audience.ADMINS);
        when(keycloak.usersWithRealmRole("admin")).thenThrow(KeycloakRoleException.unavailable("down"));
        Instant before = Instant.now();

        assertThat(service.processNext()).isTrue();

        verify(publisher, never()).publish(anyString(), anyString(), anyString());
        assertThat(row.getStatus()).isEqualTo("PENDING");
        assertThat(row.getAttempts()).isEqualTo(1);
        assertThat(row.getLastErrorCode()).isEqualTo("ADMIN_LOOKUP_FAILED");
        assertThat(row.getNextAttemptAt()).isAfter(before.plusSeconds(settings.getRetryBaseSeconds() - 1));
        assertThat(row.getSentAt()).isNull();
    }

    @Test
    @DisplayName("A broker failure for one admin retries the whole notice; repeats are ignored by their event ID")
    void brokerFailsPartWay() throws Exception {
        AccountNotificationOutbox row = due(Audience.ADMINS);
        when(keycloak.usersWithRealmRole("admin")).thenReturn(List.of("kc-admin-1", "kc-admin-2"));
        doThrow(new IllegalStateException("BROKER_DELIVERY_FAILED")).when(publisher)
            .publish(eq("role-request-pending:50:kc-admin-2"), anyString(), anyString());

        assertThat(service.processNext()).isTrue();

        verify(publisher).publish(eq("role-request-pending:50:kc-admin-1"), anyString(), anyString());
        assertThat(row.getStatus()).isEqualTo("PENDING");
        assertThat(row.getLastErrorCode()).isEqualTo("BROKER_DELIVERY_FAILED");
        assertThat(row.getSentAt()).isNull();
    }

    @Test
    @DisplayName("After the last allowed attempt the notice is left FAILED")
    void lastAttemptFails() throws Exception {
        AccountNotificationOutbox row = due(Audience.USER);
        row.setAttempts(settings.getMaxAttempts() - 1);
        doThrow(new IllegalStateException("BROKER_DELIVERY_FAILED")).when(publisher)
            .publish(anyString(), anyString(), anyString());

        assertThat(service.processNext()).isTrue();

        assertThat(row.getStatus()).isEqualTo("FAILED");
        assertThat(row.getAttempts()).isEqualTo(settings.getMaxAttempts());
    }

    @Test
    @DisplayName("An admin whose event ID would be too long is skipped; the others still get the notice")
    void tooLongEventIdSkipped() throws Exception {
        AccountNotificationOutbox row = due(Audience.ADMINS);
        String longId = "k".repeat(AccountNotificationOutboxServiceImpl.MAX_EVENT_ID_LENGTH);
        when(keycloak.usersWithRealmRole("admin")).thenReturn(List.of(longId, "kc-admin-2"));

        assertThat(service.processNext()).isTrue();

        verify(publisher).publish(eq("role-request-pending:50:kc-admin-2"), anyString(), anyString());
        verify(publisher, times(1)).publish(anyString(), anyString(), anyString());
        assertThat(row.getStatus()).isEqualTo("SENT");
    }

    @Test
    @DisplayName("With publishing off, or nothing due, no row is touched")
    void nothingToDo() {
        settings.setPublisherEnabled(false);
        assertThat(service.processNext()).isFalse();
        verifyNoInteractions(outbox);

        settings.setPublisherEnabled(true);
        when(outbox.lockNext(any())).thenReturn(Optional.empty());
        assertThat(service.processNext()).isFalse();
        verifyNoInteractions(publisher, keycloak);
    }
}
