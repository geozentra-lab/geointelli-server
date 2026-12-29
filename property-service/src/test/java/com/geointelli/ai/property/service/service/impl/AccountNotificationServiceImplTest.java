package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.geointelli.ai.property.service.entity.AccountNotificationOutbox;
import com.geointelli.ai.property.service.entity.AccountNotificationOutbox.Audience;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerification;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerificationStatus;
import com.geointelli.ai.property.service.entity.RoleGrantAction;
import com.geointelli.ai.property.service.entity.RoleGrantEvent;
import com.geointelli.ai.property.service.entity.RoleGrantSource;
import com.geointelli.ai.property.service.entity.RoleRequest;
import com.geointelli.ai.property.service.entity.RoleRequestStatus;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.AccountNotificationOutboxRepository;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The account notices written to the outbox: who receives them, their IDs and what their JSON carries. */
class AccountNotificationServiceImplTest {
    private static final Instant SUBMITTED = Instant.parse("2026-12-20T09:15:30.123456Z");
    private static final Instant DECIDED = Instant.parse("2026-12-21T14:00:00Z");

    private final AccountNotificationOutboxRepository outbox = mock(AccountNotificationOutboxRepository.class);
    private final JsonMapper json = JsonMapper.builder().addModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private final AccountNotificationServiceImpl service = new AccountNotificationServiceImpl(outbox, json);
    private User applicant;
    private RealtorLicenseVerification license;

    @BeforeEach
    void setUp() {
        applicant = new User();
        applicant.setId(5L);
        applicant.setKeycloakUserId("kc-applicant");
        applicant.setEmail(" applicant@test.invalid ");
        license = new RealtorLicenseVerification();
        license.setId(40L);
        license.setUserId(5L);
        license.setLicenseHolderName("Ann Agent");
        license.setLicensingState("FL");
        license.setLicenseNumber("SL3456789");
        license.setSubmittedAt(SUBMITTED);
        license.setStatus(RealtorLicenseVerificationStatus.PENDING_REVIEW);
        license.setReviewedByUserId(8L);
        license.setRegistrySource("Florida DBPR licensee search");
        when(outbox.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
    }

    private AccountNotificationOutbox saved() {
        ArgumentCaptor<AccountNotificationOutbox> row = ArgumentCaptor.forClass(AccountNotificationOutbox.class);
        verify(outbox).saveAndFlush(row.capture());
        return row.getValue();
    }

    private JsonNode event(AccountNotificationOutbox row) throws Exception {
        return json.readTree(row.getEventJson());
    }

    @Test
    @DisplayName("A submitted license is a notice to the admins: no recipient yet, a link to the pending review queue")
    void licenseSubmitted() throws Exception {
        service.recordLicenseSubmitted(license, applicant);

        AccountNotificationOutbox row = saved();
        assertThat(row.getAudience()).isEqualTo(Audience.ADMINS);
        assertThat(row.getRecipientKeycloakId()).isNull();
        assertThat(row.getEventId()).isEqualTo("realtor-license-submitted:40");
        assertThat(row.getEventType()).isEqualTo("REALTOR_LICENSE_SUBMITTED");
        assertThat(row.getStatus()).isEqualTo("PENDING");
        assertThat(row.getNextAttemptAt()).isNotNull();
        JsonNode event = event(row);
        assertThat(event.path("eventId").asText()).isEqualTo("realtor-license-submitted:40");
        assertThat(event.path("source").asText()).isEqualTo("property-service");
        assertThat(event.path("eventVersion").asInt()).isEqualTo(1);
        assertThat(event.path("userId").isNull()).isTrue();
        assertThat(event.path("alertRuleId").isNull()).isTrue();
        assertThat(event.path("savedSearchId").isNull()).isTrue();
        assertThat(event.path("propertyId").isNull()).isTrue();
        assertThat(event.path("sourceChangeId").asText()).isEqualTo("realtor-license:40");
        assertThat(event.path("occurredAt").asText()).isEqualTo("2026-12-20T09:15:30.123456Z");
        JsonNode payload = event.path("payload");
        assertThat(payload.path("verificationId").asLong()).isEqualTo(40L);
        assertThat(payload.path("applicantEmail").asText()).isEqualTo("applicant@test.invalid");
        assertThat(payload.path("licenseHolderName").asText()).isEqualTo("Ann Agent");
        assertThat(payload.path("licensingState").asText()).isEqualTo("FL");
        assertThat(payload.path("licenseNumber").asText()).isEqualTo("SL3456789");
        assertThat(payload.path("link").path("path").asText()).isEqualTo("/admin/realtor-licenses");
        assertThat(payload.path("link").path("query").path("status").asText()).isEqualTo("PENDING_REVIEW");
    }

    @Test
    @DisplayName("A license that is not pending gets no submitted notice")
    void licenseSubmittedOnlyWhenPending() {
        license.setStatus(RealtorLicenseVerificationStatus.VERIFIED);

        assertThatThrownBy(() -> service.recordLicenseSubmitted(license, applicant))
            .isInstanceOf(IllegalStateException.class);
        verify(outbox, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("A rejected license is a notice to the applicant with the reason; the reviewer and registry stay out")
    void licenseRejected() throws Exception {
        license.setStatus(RealtorLicenseVerificationStatus.REJECTED);
        license.setDecidedAt(DECIDED);
        license.setRejectionReason("The number does not match the name on the license.");

        service.recordLicenseRejected(license, applicant);

        AccountNotificationOutbox row = saved();
        assertThat(row.getAudience()).isEqualTo(Audience.USER);
        assertThat(row.getRecipientKeycloakId()).isEqualTo("kc-applicant");
        assertThat(row.getEventId()).isEqualTo("realtor-license-rejected:40");
        JsonNode event = event(row);
        assertThat(event.path("userId").asText()).isEqualTo("kc-applicant");
        assertThat(event.path("sourceChangeId").asText()).isEqualTo("realtor-license:40");
        assertThat(event.path("occurredAt").asText()).isEqualTo("2026-12-21T14:00:00Z");
        JsonNode payload = event.path("payload");
        assertThat(payload.path("rejectionReason").asText())
            .isEqualTo("The number does not match the name on the license.");
        assertThat(payload.path("recipientEmail").asText()).isEqualTo("applicant@test.invalid");
        assertThat(payload.path("link").path("path").asText()).isEqualTo("/settings");
        assertThat(payload.path("link").path("query").isEmpty()).isTrue();
        assertThat(row.getEventJson()).doesNotContain("Florida DBPR").doesNotContain("reviewedBy");
    }

    @Test
    @DisplayName("An applicant without a usable account email gets the rejection in the app only")
    void licenseRejectedWithoutEmail() throws Exception {
        license.setStatus(RealtorLicenseVerificationStatus.REJECTED);
        license.setDecidedAt(DECIDED);
        license.setRejectionReason("Expired.");
        applicant.setEmail("not an email");

        service.recordLicenseRejected(license, applicant);

        assertThat(event(saved()).path("payload").path("recipientEmail").isNull()).isTrue();
    }

    @Test
    @DisplayName("A revoked role is a notice to the user with the reason and its source; the admin stays out")
    void roleRevoked() throws Exception {
        RoleGrantEvent revocation = revocation(RoleGrantAction.REVOKE);

        service.recordRoleRevoked(revocation, applicant);

        AccountNotificationOutbox row = saved();
        assertThat(row.getAudience()).isEqualTo(Audience.USER);
        assertThat(row.getRecipientKeycloakId()).isEqualTo("kc-applicant");
        assertThat(row.getEventId()).isEqualTo("role-revoked:90");
        assertThat(row.getEventType()).isEqualTo("ROLE_REVOKED");
        JsonNode event = event(row);
        assertThat(event.path("sourceChangeId").asText()).isEqualTo("role-grant-event:90");
        assertThat(event.path("occurredAt").asText()).isEqualTo("2026-12-21T14:00:00Z");
        JsonNode payload = event.path("payload");
        assertThat(payload.path("roleGrantEventId").asLong()).isEqualTo(90L);
        assertThat(payload.path("role").asText()).isEqualTo("lender");
        assertThat(payload.path("reason").asText()).isEqualTo("Organization closed");
        assertThat(payload.path("source").asText()).isEqualTo("ADMIN_REVOCATION");
        assertThat(payload.path("link").path("path").asText()).isEqualTo("/settings");
        assertThat(row.getEventJson()).doesNotContain("decidedBy");
    }

    @Test
    @DisplayName("A grant is not a revocation and gets no notice")
    void roleRevokedOnlyForRevocations() {
        assertThatThrownBy(() -> service.recordRoleRevoked(revocation(RoleGrantAction.GRANT), applicant))
            .isInstanceOf(IllegalStateException.class);
        verify(outbox, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("A waiting role request is a notice to the admins, linking to the pending requests for that role")
    void roleRequestPending() throws Exception {
        RoleRequest request = new RoleRequest();
        request.setId(50L);
        request.setUserId(5L);
        request.setRequestedRole("lender");
        request.setOrganizationName("Acme Mortgage");
        request.setStatus(RoleRequestStatus.PENDING);
        request.setDecisionReason(RoleRequestServiceImpl.UNVERIFIED_EMAIL_REASON);
        request.setCreatedAt(SUBMITTED);

        service.recordRoleRequestPending(request, applicant);

        AccountNotificationOutbox row = saved();
        assertThat(row.getAudience()).isEqualTo(Audience.ADMINS);
        assertThat(row.getRecipientKeycloakId()).isNull();
        assertThat(row.getEventId()).isEqualTo("role-request-pending:50");
        JsonNode event = event(row);
        assertThat(event.path("sourceChangeId").asText()).isEqualTo("role-request:50");
        JsonNode payload = event.path("payload");
        assertThat(payload.path("role").asText()).isEqualTo("lender");
        assertThat(payload.path("organizationName").asText()).isEqualTo("Acme Mortgage");
        assertThat(payload.path("waitingReason").asText()).isEqualTo(RoleRequestServiceImpl.UNVERIFIED_EMAIL_REASON);
        assertThat(payload.path("applicantEmail").asText()).isEqualTo("applicant@test.invalid");
        assertThat(row.getEventJson())
            .contains("\"link\":{\"path\":\"/admin/role-requests\","
                + "\"query\":{\"status\":\"PENDING\",\"role\":\"lender\"}}");
    }

    @Test
    @DisplayName("A change that already has its notice is not written again")
    void writtenOnce() {
        when(outbox.existsByEventId("role-revoked:90")).thenReturn(true);

        service.recordRoleRevoked(revocation(RoleGrantAction.REVOKE), applicant);

        verify(outbox, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("A notice to one user needs that user's Keycloak ID")
    void userNoticeNeedsRecipient() {
        applicant.setKeycloakUserId(" ");

        assertThatThrownBy(() -> service.recordRoleRevoked(revocation(RoleGrantAction.REVOKE), applicant))
            .isInstanceOf(IllegalStateException.class);
        verify(outbox, never()).saveAndFlush(any());
    }

    private static RoleGrantEvent revocation(RoleGrantAction action) {
        RoleGrantEvent event = new RoleGrantEvent();
        event.setId(90L);
        event.setUserId(5L);
        event.setRole("lender");
        event.setAction(action);
        event.setSource(RoleGrantSource.ADMIN_REVOCATION);
        event.setReason("Organization closed");
        event.setDecidedByUserId(8L);
        event.setCreatedAt(DECIDED);
        return event;
    }
}
