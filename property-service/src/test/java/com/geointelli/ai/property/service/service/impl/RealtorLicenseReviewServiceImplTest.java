package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.RealtorLicenseDecisionRequest;
import com.geointelli.ai.property.service.dto.RealtorLicenseReviewDTO;
import com.geointelli.ai.property.service.entity.RealtorLicenseDecisionMethod;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerification;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerificationStatus;
import com.geointelli.ai.property.service.entity.RoleGrantSource;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.exception.KeycloakRoleException;
import com.geointelli.ai.property.service.repository.RealtorLicenseVerificationRepository;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.AccountNotificationService;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.RealtorLicenseNotificationService;
import com.geointelli.ai.property.service.service.RoleGrantService;

/** Manual decisions on realtor license submissions, including a license that expired while pending. */
class RealtorLicenseReviewServiceImplTest {
    private static final long ID = 41L;
    private static final RealtorLicenseDecisionRequest APPROVE =
        new RealtorLicenseDecisionRequest("Florida DBPR licensee search", null);
    private static final RealtorLicenseDecisionRequest REJECT =
        new RealtorLicenseDecisionRequest("Florida DBPR licensee search", "License expired before review.");

    private RealtorLicenseVerificationRepository repository;
    private RoleGrantService roleGrants;
    private RealtorLicenseReviewServiceImpl service;
    private RealtorLicenseVerification row;
    private User applicant;
    private User admin;
    private UserRepository users;
    private RealtorLicenseNotificationService verifiedNotices;
    private AccountNotificationService notices;

    @BeforeEach
    void setUp() {
        repository = mock(RealtorLicenseVerificationRepository.class);
        users = mock(UserRepository.class);
        CurrentUserService currentUser = mock(CurrentUserService.class);
        roleGrants = mock(RoleGrantService.class);
        admin = new User();
        admin.setId(8L);
        admin.setEmail("admin@test.invalid");
        when(currentUser.getCurrentUserEntity()).thenReturn(admin);
        applicant = new User();
        applicant.setId(5L);
        applicant.setKeycloakUserId("kc-applicant");
        applicant.setEmail("applicant@test.invalid");
        when(users.findById(any())).thenReturn(Optional.empty());
        when(users.findById(5L)).thenReturn(Optional.of(applicant));
        verifiedNotices = mock(RealtorLicenseNotificationService.class);
        notices = mock(AccountNotificationService.class);
        service = new RealtorLicenseReviewServiceImpl(repository, users, currentUser, roleGrants, verifiedNotices,
            notices);

        row = new RealtorLicenseVerification();
        row.setId(ID);
        row.setUserId(5L);
        row.setLicenseHolderName("Test Applicant");
        row.setLicensingState("FL");
        row.setLicenseNumber("SL3456789");
        row.setStatus(RealtorLicenseVerificationStatus.PENDING_REVIEW);
        when(repository.findByIdForUpdate(ID)).thenReturn(Optional.of(row));
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    @Test
    @DisplayName("A license that expired while the submission was pending cannot be approved, and nothing is written")
    void whenExpiredWhilePending_thenApproveRefused() {
        row.setLicenseExpirationDate(today().minusDays(1));

        assertThatThrownBy(() -> service.approve(ID, APPROVE))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(error.getReason()).contains("expired on " + today().minusDays(1)).contains("reject it");
            });
        verify(repository, never()).saveAndFlush(any());
        assertThat(row.getStatus()).isEqualTo(RealtorLicenseVerificationStatus.PENDING_REVIEW);
    }

    @Test
    @DisplayName("A license expiring today can still be approved (same rule as submission)")
    void whenExpiringToday_thenApproved() {
        row.setLicenseExpirationDate(today());

        RealtorLicenseReviewDTO decided = service.approve(ID, APPROVE);

        assertThat(decided.status()).isEqualTo(RealtorLicenseVerificationStatus.VERIFIED);
        assertThat(decided.decisionMethod()).isEqualTo(RealtorLicenseDecisionMethod.MANUAL);
        assertThat(decided.reviewedByUserId()).isEqualTo(8L);
        // SCRUM-239: the reviewer is the current user, so no lookup is needed for their e-mail
        assertThat(decided.reviewedByEmail()).isEqualTo("admin@test.invalid");
        assertThat(decided.applicantEmail()).isEqualTo("applicant@test.invalid");
        verify(users, never()).findById(8L);
    }

    @Test
    @DisplayName("A submission without an expiration date is decided on the registry check alone")
    void whenNoExpirationDate_thenApproved() {
        row.setLicenseExpirationDate(null);

        assertThat(service.approve(ID, APPROVE).status()).isEqualTo(RealtorLicenseVerificationStatus.VERIFIED);
    }

    @Test
    @DisplayName("An expired license can still be rejected with a reason")
    void whenExpired_thenRejectAllowed() {
        row.setLicenseExpirationDate(today().minusDays(30));

        RealtorLicenseReviewDTO decided = service.reject(ID, REJECT);

        assertThat(decided.status()).isEqualTo(RealtorLicenseVerificationStatus.REJECTED);
        assertThat(decided.rejectionReason()).isEqualTo("License expired before review.");
        assertThat(decided.reviewedByEmail()).isEqualTo("admin@test.invalid");
    }

    @Test
    @DisplayName("SCRUM-204: approval grants the realtor realm role before the decision is written")
    void whenApproved_thenRealtorRoleGranted() {
        service.approve(ID, APPROVE);

        var order = inOrder(roleGrants, repository);
        order.verify(roleGrants).grant(eq(applicant), eq("realtor"), eq(RoleGrantSource.REALTOR_LICENSE), eq(ID),
            contains("Florida DBPR licensee search"), eq(8L));
        order.verify(repository).saveAndFlush(row);
    }

    @Test
    @DisplayName("SCRUM-204: when Keycloak fails the submission stays PENDING_REVIEW and nothing is written")
    void whenKeycloakFails_thenStaysPending() {
        when(roleGrants.grant(any(), any(), any(), any(), any(), any()))
            .thenThrow(KeycloakRoleException.unavailable("Keycloak could not be reached; nothing was changed"));

        assertThatThrownBy(() -> service.approve(ID, APPROVE))
            .isInstanceOfSatisfying(KeycloakRoleException.class,
                error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verify(repository, never()).saveAndFlush(any());
        assertThat(row.getStatus()).isEqualTo(RealtorLicenseVerificationStatus.PENDING_REVIEW);
    }

    @Test
    @DisplayName("SCRUM-204: a rejection never touches Keycloak")
    void whenRejected_thenNoRoleChange() {
        service.reject(ID, REJECT);

        verifyNoInteractions(roleGrants);
    }

    @Test
    @DisplayName("A rejection tells the applicant, with the saved decision; the verified notice is not written")
    void whenRejected_thenApplicantNotified() {
        service.reject(ID, REJECT);

        verify(notices).recordLicenseRejected(row, applicant);
        assertThat(row.getRejectionReason()).isEqualTo("License expired before review.");
        assertThat(row.getDecidedAt()).isNotNull();
        verifyNoInteractions(verifiedNotices);
    }

    @Test
    @DisplayName("An approval writes the verified notice only, not the rejection notice")
    void whenApproved_thenOnlyVerifiedNotice() {
        service.approve(ID, APPROVE);

        verify(verifiedNotices).recordVerified(row, applicant);
        verifyNoInteractions(notices);
    }

    @Test
    @DisplayName("A rejection of an applicant whose account is gone is still recorded, without a notice")
    void whenApplicantMissing_thenRejectedWithoutNotice() {
        row.setUserId(99L);

        service.reject(ID, REJECT);

        assertThat(row.getStatus()).isEqualTo(RealtorLicenseVerificationStatus.REJECTED);
        verifyNoInteractions(notices);
    }

    @Test
    @DisplayName("An already decided submission reports that first, even when its license has since expired")
    void whenAlreadyDecided_thenDecidedConflictFirst() {
        row.setStatus(RealtorLicenseVerificationStatus.VERIFIED);
        row.setLicenseExpirationDate(today().minusDays(1));

        assertThatThrownBy(() -> service.approve(ID, APPROVE))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getReason()).contains("already decided"));
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("SCRUM-239: the review queue names applicants and reviewers by e-mail, read in one query")
    void whenListed_thenReviewerEmailsInOneQuery() {
        RealtorLicenseVerification manual = submission(42L, 5L, RealtorLicenseVerificationStatus.VERIFIED, 8L);
        RealtorLicenseVerification pending = submission(43L, 6L, RealtorLicenseVerificationStatus.PENDING_REVIEW, null);
        RealtorLicenseVerification automatic = submission(44L, 5L, RealtorLicenseVerificationStatus.VERIFIED, null);
        when(repository.findAllByOrderByIdDesc(any())).thenReturn(
            new PageImpl<>(List.of(manual, pending, automatic), PageRequest.of(0, 20), 3));
        when(users.findAllById(any())).thenReturn(List.of(applicant, admin));

        var page = service.list(null, 0, 20);

        verify(users).findAllById(Set.of(5L, 6L, 8L));
        verify(users, never()).findById(any());
        assertThat(page.content()).extracting(r -> r.id(), r -> r.reviewedByUserId(), r -> r.reviewedByEmail())
            .containsExactly(
                tuple(42L, 8L, "admin@test.invalid"),
                tuple(43L, null, null),
                tuple(44L, null, null));
        assertThat(page.content()).extracting(r -> r.applicantEmail())
            .containsExactly("applicant@test.invalid", null, "applicant@test.invalid");
    }

    @Test
    @DisplayName("SCRUM-239: one submission names its applicant and reviewer in one query")
    void whenReadById_thenReviewerEmail() {
        when(repository.findById(42L))
            .thenReturn(Optional.of(submission(42L, 5L, RealtorLicenseVerificationStatus.REJECTED, 8L)));
        when(users.findAllById(Set.of(5L, 8L))).thenReturn(List.of(applicant, admin));

        RealtorLicenseReviewDTO read = service.get(42L);

        assertThat(read.applicantEmail()).isEqualTo("applicant@test.invalid");
        assertThat(read.reviewedByUserId()).isEqualTo(8L);
        assertThat(read.reviewedByEmail()).isEqualTo("admin@test.invalid");
        verify(users, never()).findById(any());
    }

    private static RealtorLicenseVerification submission(long id, long userId, RealtorLicenseVerificationStatus status,
                                                         Long reviewedBy) {
        RealtorLicenseVerification submission = new RealtorLicenseVerification();
        submission.setId(id);
        submission.setUserId(userId);
        submission.setLicenseHolderName("Test Applicant");
        submission.setLicensingState("FL");
        submission.setLicenseNumber("SL" + id);
        submission.setStatus(status);
        submission.setReviewedByUserId(reviewedBy);
        submission.setDecisionMethod(reviewedBy == null ? null : RealtorLicenseDecisionMethod.MANUAL);
        return submission;
    }
}
