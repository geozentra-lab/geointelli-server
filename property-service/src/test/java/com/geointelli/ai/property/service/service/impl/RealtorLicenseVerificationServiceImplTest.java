package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.config.AuthoritiesConverter;
import com.geointelli.ai.property.service.dto.RealtorLicenseSubmissionRequest;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerification;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.RealtorLicenseVerificationRepository;
import com.geointelli.ai.property.service.service.AccountNotificationService;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.OnboardingService;

/** License submission, the one professional role per account rule (SCRUM-204), and the state and number rules (SCRUM-252). */
class RealtorLicenseVerificationServiceImplTest {

    private final RealtorLicenseVerificationRepository verifications = mock(RealtorLicenseVerificationRepository.class);
    private final CurrentUserService currentUser = mock(CurrentUserService.class);
    private final OnboardingService accountRoles = mock(OnboardingService.class);
    private final AccountNotificationService notices = mock(AccountNotificationService.class);
    private final RealtorLicenseVerificationServiceImpl service =
        new RealtorLicenseVerificationServiceImpl(verifications, currentUser, accountRoles, notices);
    private final RealtorLicenseSubmissionRequest request =
        new RealtorLicenseSubmissionRequest("Ann Agent", "fl", "SL123", null, null, null);
    private User user;

    @BeforeEach
    void setUp() {
        user = new User();
        user.setId(7L);
        when(currentUser.getCurrentUserEntity()).thenReturn(user);
        when(verifications.saveAndFlush(any())).thenAnswer(call -> {
            RealtorLicenseVerification row = call.getArgument(0);
            row.setId(40L);
            return row;
        });
        var claims = Map.<String, Object>of("realm_access", Map.of("roles", List.of("lender")));
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("kc-7").claims(c -> c.putAll(claims)).build();
        SecurityContextHolder.getContext()
            .setAuthentication(new JwtAuthenticationToken(jwt, new AuthoritiesConverter().convert(claims)));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("A lender account cannot submit a realtor license (409); nothing is saved, onboarding unchanged")
    void otherProfessionalRoleRefused() {
        when(accountRoles.heldProfessionalRoles(eq(user), any())).thenReturn(Set.of("lender"));
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Your account is already a lender account"))
            .when(accountRoles).requireNoOtherProfessionalRole(user, "realtor", Set.of("lender"));

        assertThatThrownBy(() -> service.submit(request)).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("already a lender account");

        verify(verifications, never()).saveAndFlush(any());
        verify(accountRoles, never()).markCompleted(any());
        verify(notices, never()).recordLicenseSubmitted(any(), any());
    }

    @Test
    @DisplayName("An accepted submission is PENDING_REVIEW and answers the onboarding page")
    void submissionCompletesOnboarding() {
        var saved = service.submit(request);

        assertThat(saved.status().name()).isEqualTo("PENDING_REVIEW");
        verify(accountRoles).requireNoOtherProfessionalRole(eq(user), eq("realtor"), anySet());
        verify(accountRoles).markCompleted(user);
    }

    @Test
    @DisplayName("An accepted submission tells the admins it waits for review, with the saved row and the applicant")
    void submissionNotifiesAdmins() {
        service.submit(request);

        ArgumentCaptor<RealtorLicenseVerification> row = ArgumentCaptor.forClass(RealtorLicenseVerification.class);
        verify(notices).recordLicenseSubmitted(row.capture(), eq(user));
        assertThat(row.getValue().getId()).isEqualTo(40L);
        assertThat(row.getValue().getStatus().name()).isEqualTo("PENDING_REVIEW");
    }

    private RealtorLicenseSubmissionRequest withStateAndNumber(String state, String number) {
        return new RealtorLicenseSubmissionRequest("Ann Agent", state, number, null, null, null);
    }

    @ParameterizedTest(name = "state {0}, number \"{1}\" is saved as {2} / {3}")
    @CsvSource(delimiter = '|', value = {
        "NY|10401234567|NY|10401234567",
        "pr|PR-123|PR|PR-123",
        " tx |0123456|TX|0123456",
        "DC|BK-12.345|DC|BK-12.345",
        "CA|' SL 123 '|CA|SL 123"})
    @DisplayName("Any U.S. state, DC or territory and a well-formed number are accepted and saved upper-cased and trimmed")
    void anyStateAccepted(String state, String number, String savedState, String savedNumber) {
        service.submit(withStateAndNumber(state, number));

        ArgumentCaptor<RealtorLicenseVerification> row = ArgumentCaptor.forClass(RealtorLicenseVerification.class);
        verify(verifications).saveAndFlush(row.capture());
        assertThat(row.getValue().getLicensingState()).isEqualTo(savedState);
        assertThat(row.getValue().getLicenseNumber()).isEqualTo(savedNumber);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ZZ", "XX", "zz"})
    @DisplayName("A code that is not a U.S. state, district or territory is refused (400); nothing is saved")
    void unknownStateRefused(String state) {
        assertThatThrownBy(() -> service.submit(withStateAndNumber(state, "SL123")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("licensingState " + state.toUpperCase() + " is not a U.S. state, district or territory code");

        verify(verifications, never()).saveAndFlush(any());
        verify(accountRoles, never()).markCompleted(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "SL-ABC", "...", "SL#123", "12/34", "SL_123", "12\t34", "SL123!"})
    @DisplayName("A license number with no digit or a forbidden character is refused (400); nothing is saved")
    void badLicenseNumberRefused(String number) {
        assertThatThrownBy(() -> service.submit(withStateAndNumber("NY", number)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("licenseNumber may contain only letters, digits, spaces, hyphens and periods, "
                + "and must contain at least one digit");

        verify(verifications, never()).saveAndFlush(any());
        verify(accountRoles, never()).markCompleted(any());
    }
}
