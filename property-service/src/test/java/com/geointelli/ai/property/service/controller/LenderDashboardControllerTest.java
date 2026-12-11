package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.*;
import com.geointelli.ai.property.service.entity.LenderLoanType;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.LenderApplicationPipelineCardService;
import com.geointelli.ai.property.service.service.LenderApprovedFundedService;
import com.geointelli.ai.property.service.service.LenderCollateralExposureCardService;
import com.geointelli.ai.property.service.service.LenderDashboardService;
import com.geointelli.ai.property.service.service.LenderDashboardMortgageContextService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(LenderDashboardController.class)
@AutoConfigureMockMvc(addFilters = false)
public class LenderDashboardControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockBean
    LenderDashboardMortgageContextService mortgageContextService;

    @MockBean
    LenderApprovedFundedService approvedFundedService;

    @MockBean
    LenderApplicationPipelineCardService applicationPipelineService;

    @MockBean
    LenderCollateralExposureCardService collateralExposureService;

    @MockBean
    LenderDashboardService dashboardService;

    @MockBean
    CurrentUserService currentUserService;

    @Nested
    @DisplayName("Test Mortgage Context Card Endpoint")
    class MortgageContextTest {

        private static final String URL = "/api/dashboards/lender/mortgage-context";

        @Test
        @DisplayName("When inputs are valid, then return 200 with the OK card")
        void whenInputsAreValid_thenReturn200WithOkCard() throws Exception {
            // Arrange
            MortgageContextCardDTO card = new MortgageContextCardDTO(
                    MortgageContextCardDTO.SCOPE_SUPPLIED_INPUTS, LocalDateTime.now(), MortgageContextCardDTO.STATUS_OK, null,
                    new RateAssumptions(BigDecimal.valueOf(3.5), 30, MortgageContextCardDTO.RATE_SOURCE),
                    new MortgageCalculationResponse(new BigDecimal("320000.00"), new BigDecimal("1436.94"),
                            null, null, null, new BigDecimal("1436.94")));
            when(mortgageContextService.getMortgageContextCard(any(MortgageCalculationRequest.class))).thenReturn(card);

            // Act & Assert
            mockMvc.perform(get(URL)
                            .param("price", "400000")
                            .param("downPayment", "80000")
                            .param("annualInterestRate", "3.5")
                            .param("loanTermYears", "30"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("OK"))
                    .andExpect(jsonPath("$.scope").value("SUPPLIED_INPUTS"))
                    .andExpect(jsonPath("$.assumptions.rateSource").value(MortgageContextCardDTO.RATE_SOURCE))
                    .andExpect(jsonPath("$.mortgage.loanAmount").value(320000.00))
                    .andExpect(jsonPath("$.mortgage.monthlyPrincipalAndInterest").value(1436.94));
        }

        @Test
        @DisplayName("When query parameters are supplied, then they are bound to the request passed to the service")
        void whenParamsAreSupplied_thenBindThemToRequest() throws Exception {
            // Arrange
            ArgumentCaptor<MortgageCalculationRequest> captor = ArgumentCaptor.forClass(MortgageCalculationRequest.class);

            // Act
            mockMvc.perform(get(URL)
                            .param("price", "400000")
                            .param("downPayment", "80000")
                            .param("annualInterestRate", "3.5")
                            .param("loanTermYears", "30")
                            .param("monthlyHoaFees", "150"))
                    .andExpect(status().isOk());

            // Assert
            verify(mortgageContextService).getMortgageContextCard(captor.capture());
            MortgageCalculationRequest inputs = captor.getValue();
            assertEquals(new BigDecimal("400000"), inputs.price());
            assertEquals(new BigDecimal("80000"), inputs.downPayment());
            assertEquals(new BigDecimal("3.5"), inputs.annualInterestRate());
            assertEquals(30, inputs.loanTermYears());
            assertEquals(new BigDecimal("150"), inputs.monthlyHoaFees());
            assertNull(inputs.annualPropertyTax());
        }

        @Test
        @DisplayName("When no input is supplied, then return 200 with the UNAVAILABLE card")
        void whenNoInputIsSupplied_thenReturn200WithUnavailableCard() throws Exception {
            // Arrange
            MortgageContextCardDTO card = new MortgageContextCardDTO(
                    MortgageContextCardDTO.SCOPE_SUPPLIED_INPUTS, LocalDateTime.now(),
                    MortgageContextCardDTO.STATUS_UNAVAILABLE, "No mortgage inputs supplied", null, null);
            when(mortgageContextService.getMortgageContextCard(any(MortgageCalculationRequest.class))).thenReturn(card);

            // Act & Assert
            mockMvc.perform(get(URL))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UNAVAILABLE"))
                    .andExpect(jsonPath("$.error").value("No mortgage inputs supplied"))
                    .andExpect(jsonPath("$.assumptions").doesNotExist())
                    .andExpect(jsonPath("$.mortgage").doesNotExist());
        }

        @Test
        @DisplayName("When the service rejects the inputs, then return 400")
        void whenServiceRejectsInputs_thenReturn400() throws Exception {
            // Arrange
            when(mortgageContextService.getMortgageContextCard(any(MortgageCalculationRequest.class)))
                    .thenThrow(new IllegalArgumentException("downPayment must not exceed price"));

            // Act & Assert
            mockMvc.perform(get(URL)
                            .param("price", "400000")
                            .param("downPayment", "500000")
                            .param("annualInterestRate", "3.5")
                            .param("loanTermYears", "30"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("Bad Request"))
                    .andExpect(jsonPath("$.message").value("downPayment must not exceed price"));
        }

        @Test
        @DisplayName("When a parameter is not a number, then return 400 without calling the service")
        void whenParamIsNotANumber_thenReturn400() throws Exception {
            // Act & Assert
            mockMvc.perform(get(URL).param("price", "abc"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("Bad Request"));
            verifyNoInteractions(mortgageContextService);
        }
    }

    @Nested
    @DisplayName("Test Approved, Funded And Loan-Mix Card Endpoint")
    class ApprovedFundedTest {

        private static final String URL = "/api/dashboards/lender/approved-funded";
        private static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);
        private static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);

        private void givenCurrentUser() {
            User user = new User();
            user.setId(7L);
            when(currentUserService.getCurrentUserEntity()).thenReturn(user);
        }

        @Test
        @DisplayName("When the period is valid, then return 200 with approved, funded and the loan mix")
        void whenValid_thenReturnCard() throws Exception {
            // Arrange
            givenCurrentUser();
            LenderApprovedFundedCardDTO card = new LenderApprovedFundedCardDTO(42L, "USD",
                    LenderApprovedFundedCardDTO.STATUS_OK, null, Instant.parse("2026-10-15T12:00:00Z"),
                    new LenderApprovedFundedCardDTO.Period(OCT_1, OCT_31, "UTC"),
                    new LenderApprovedFundedCardDTO.AmountTotal(12, new BigDecimal("3600000.00")),
                    new LenderApprovedFundedCardDTO.AmountTotal(10, new BigDecimal("3000000.00")),
                    List.of(new LenderApprovedFundedCardDTO.LoanMixEntry(LenderLoanType.FHA, 2, new BigDecimal("540000.00")),
                            new LenderApprovedFundedCardDTO.LoanMixEntry(LenderLoanType.UNKNOWN, 1, new BigDecimal("250000.00"))),
                    "note");
            when(approvedFundedService.getCard(7L, 42L, OCT_1, OCT_31)).thenReturn(card);

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "42")
                            .param("fromDate", "2026-10-01").param("toDate", "2026-10-31"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.organizationId").value(42))
                    .andExpect(jsonPath("$.currency").value("USD"))
                    .andExpect(jsonPath("$.period.fromDate").value("2026-10-01"))
                    .andExpect(jsonPath("$.period.timeZone").value("UTC"))
                    .andExpect(jsonPath("$.approved.count").value(12))
                    .andExpect(jsonPath("$.funded.totalAmount").value(3000000.00))
                    .andExpect(jsonPath("$.fundedLoanMix[1].loanType").value("UNKNOWN"))
                    .andExpect(jsonPath("$.generatedAt").value("2026-10-15T12:00:00Z"));
        }

        @Test
        @DisplayName("When no dates are given, then pass null dates to the service")
        void whenNoDates_thenPassNull() throws Exception {
            // Arrange
            givenCurrentUser();

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "42")).andExpect(status().isOk());
            verify(approvedFundedService).getCard(7L, 42L, null, null);
        }

        @Test
        @DisplayName("When organizationId is missing, then return 400 without calling the service")
        void whenOrganizationMissing_thenReturn400() throws Exception {
            // Act & Assert
            mockMvc.perform(get(URL)).andExpect(status().isBadRequest());
            verifyNoInteractions(approvedFundedService);
        }

        @Test
        @DisplayName("When a date is not yyyy-MM-dd, then return 400 without calling the service")
        void whenBadDate_thenReturn400() throws Exception {
            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "42").param("fromDate", "01/10/2026")
                            .param("toDate", "2026-10-31"))
                    .andExpect(status().isBadRequest());
            verifyNoInteractions(approvedFundedService);
        }

        @Test
        @DisplayName("When the service rejects the period, then return 400")
        void whenServiceRejectsPeriod_thenReturn400() throws Exception {
            // Arrange
            givenCurrentUser();
            when(approvedFundedService.getCard(7L, 42L, OCT_31, OCT_1))
                    .thenThrow(new IllegalArgumentException("fromDate must not be after toDate"));

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "42")
                            .param("fromDate", "2026-10-31").param("toDate", "2026-10-01"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("fromDate must not be after toDate"));
        }

        @Test
        @DisplayName("When the user is not a member, then return 404")
        void whenNotMember_thenReturn404() throws Exception {
            // Arrange
            givenCurrentUser();
            when(approvedFundedService.getCard(7L, 9L, null, null))
                    .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "9"))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    @DisplayName("Test Collateral Exposure Card Endpoint")
    class CollateralExposureTest {

        private static final String URL = "/api/dashboards/lender/collateral-exposure";

        private void givenCurrentUser() {
            User user = new User();
            user.setId(7L);
            when(currentUserService.getCurrentUserEntity()).thenReturn(user);
        }

        @Test
        @DisplayName("When the organization is given, then return 200 with the card of the current user's organization")
        void whenValid_thenReturnCard() throws Exception {
            // Arrange
            givenCurrentUser();
            LenderCollateralExposureCardDTO card = new LenderCollateralExposureCardDTO(42L,
                    LenderCollateralExposureCardDTO.STATUS_OK, null, Instant.parse("2026-12-02T10:00:00Z"),
                    List.of(), 3L, 2, 1, false, "USD",
                    new LenderCollateralExposureCardDTO.Collateral(1, 1, 0, new BigDecimal("800000.00"),
                            new BigDecimal("1000000.00"), new BigDecimal("80.00"), List.of(), List.of()),
                    new LenderCollateralExposureCardDTO.Geography(List.of(), List.of(), List.of()),
                    new LenderCollateralExposureCardDTO.RiskSummary(List.of(), List.of()), "note",
                    LenderCollateralAnalysisDTO.DISCLAIMER);
            when(collateralExposureService.getCard(7L, 42L)).thenReturn(card);

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "42"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.organizationId").value(42))
                    .andExpect(jsonPath("$.status").value("OK"))
                    .andExpect(jsonPath("$.analyzedApplications").value(2))
                    .andExpect(jsonPath("$.failedApplications").value(1))
                    .andExpect(jsonPath("$.collateral.aggregateLtvPercent").value(80.00))
                    .andExpect(jsonPath("$.generatedAt").value("2026-12-02T10:00:00Z"))
                    .andExpect(jsonPath("$.disclaimer").value(LenderCollateralAnalysisDTO.DISCLAIMER));
        }

        @Test
        @DisplayName("When organizationId is missing or not a number, then return 400 without calling the service")
        void whenOrganizationInvalid_thenReturn400() throws Exception {
            // Act & Assert
            mockMvc.perform(get(URL)).andExpect(status().isBadRequest());
            mockMvc.perform(get(URL).param("organizationId", "abc")).andExpect(status().isBadRequest());
            verifyNoInteractions(collateralExposureService);
        }

        @Test
        @DisplayName("When the service rejects the organization id, then return 400")
        void whenServiceRejectsId_thenReturn400() throws Exception {
            // Arrange
            givenCurrentUser();
            when(collateralExposureService.getCard(7L, 0L))
                    .thenThrow(new IllegalArgumentException("organizationId must be positive"));

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "0")).andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("When the user is not a member, then return 404")
        void whenNotMember_thenReturn404() throws Exception {
            // Arrange
            givenCurrentUser();
            when(collateralExposureService.getCard(7L, 9L))
                    .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "9")).andExpect(status().isNotFound());
        }
    }

    @Nested
    @DisplayName("Test Composed Lender Dashboard Endpoint")
    class DashboardTest {

        private static final String URL = "/api/dashboards/lender";
        private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");
        private static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);
        private static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);

        private void givenCurrentUser() {
            User user = new User();
            user.setId(7L);
            when(currentUserService.getCurrentUserEntity()).thenReturn(user);
        }

        /** A PARTIAL dashboard: the collateral card failed and has null counts. */
        private LenderDashboardDTO partialDashboard() {
            LenderApprovedFundedCardDTO.Period period = new LenderApprovedFundedCardDTO.Period(OCT_1, OCT_31, "UTC");
            LenderDashboardDTO dashboard = new LenderDashboardDTO();
            dashboard.setOrganizationId(42L);
            dashboard.setOrganizationName("Sunshine Lending");
            dashboard.setStatus(LenderDashboardDTO.STATUS_PARTIAL);
            dashboard.setFailedCards(List.of(LenderDashboardDTO.CARD_COLLATERAL_EXPOSURE));
            dashboard.setGeneratedAt(NOW);
            dashboard.setPeriod(period);
            dashboard.setApplicationPipeline(new LenderApplicationPipelineCardDTO(42L,
                    LenderApplicationPipelineCardDTO.STATUS_OK, null, NOW, null, 3L, List.of(), "note"));
            dashboard.setApprovedFunded(new LenderApprovedFundedCardDTO(42L, "USD", LenderApprovedFundedCardDTO.STATUS_OK,
                    null, NOW, period, new LenderApprovedFundedCardDTO.AmountTotal(2, new BigDecimal("370000.00")),
                    new LenderApprovedFundedCardDTO.AmountTotal(1, new BigDecimal("270000.00")), List.of(), "note"));
            dashboard.setCollateralExposure(new LenderCollateralExposureCardDTO(42L,
                    LenderCollateralExposureCardDTO.STATUS_ERROR, "This card could not be loaded; the other cards are "
                    + "not affected.", NOW, null, null, null, null, null, null, null, null, null, null,
                    LenderCollateralAnalysisDTO.DISCLAIMER));
            dashboard.setMortgageContext(new MortgageContextCardDTO(MortgageContextCardDTO.SCOPE_SUPPLIED_INPUTS,
                    LocalDateTime.of(2026, 12, 9, 10, 0), MortgageContextCardDTO.STATUS_UNAVAILABLE,
                    "No mortgage inputs supplied", null, null));
            dashboard.setNote("note");
            return dashboard;
        }

        @Test
        @DisplayName("When the organization is given, then return 200 with the four cards; a failed card has null counts")
        void whenValid_thenReturnDashboard() throws Exception {
            // Arrange
            givenCurrentUser();
            when(dashboardService.getDashboard(7L, 42L, OCT_1, OCT_31,
                    new MortgageCalculationRequest(null, null, null, null, null, null, null)))
                    .thenReturn(partialDashboard());

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "42")
                            .param("fromDate", "2026-10-01").param("toDate", "2026-10-31"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.organizationId").value(42))
                    .andExpect(jsonPath("$.organizationName").value("Sunshine Lending"))
                    .andExpect(jsonPath("$.status").value("PARTIAL"))
                    .andExpect(jsonPath("$.failedCards[0]").value("collateralExposure"))
                    .andExpect(jsonPath("$.generatedAt").value("2026-12-09T10:00:00Z"))
                    .andExpect(jsonPath("$.period.fromDate").value("2026-10-01"))
                    .andExpect(jsonPath("$.applicationPipeline.totalApplications").value(3))
                    .andExpect(jsonPath("$.approvedFunded.approved.totalAmount").value(370000.00))
                    .andExpect(jsonPath("$.collateralExposure.status").value("ERROR"))
                    .andExpect(jsonPath("$.collateralExposure.totalApplications").value(nullValue()))
                    .andExpect(jsonPath("$.collateralExposure.analyzedApplications").value(nullValue()))
                    .andExpect(jsonPath("$.collateralExposure.collateral").value(nullValue()))
                    .andExpect(jsonPath("$.mortgageContext.status").value("UNAVAILABLE"));
        }

        @Test
        @DisplayName("When mortgage inputs are given, then they are bound and passed to the service")
        void whenMortgageInputs_thenBindThem() throws Exception {
            // Arrange
            givenCurrentUser();
            ArgumentCaptor<MortgageCalculationRequest> captor = ArgumentCaptor.forClass(MortgageCalculationRequest.class);

            // Act
            mockMvc.perform(get(URL).param("organizationId", "42").param("price", "400000")
                            .param("downPayment", "80000").param("annualInterestRate", "6.5")
                            .param("loanTermYears", "30"))
                    .andExpect(status().isOk());

            // Assert
            verify(dashboardService).getDashboard(eq(7L), eq(42L), isNull(), isNull(), captor.capture());
            assertEquals(0, new BigDecimal("400000").compareTo(captor.getValue().price()));
            assertEquals(0, new BigDecimal("80000").compareTo(captor.getValue().downPayment()));
            assertEquals(0, new BigDecimal("6.5").compareTo(captor.getValue().annualInterestRate()));
            assertEquals(30, captor.getValue().loanTermYears());
        }

        @Test
        @DisplayName("When organizationId is missing or not a number, then return 400 without calling the service")
        void whenOrganizationInvalid_thenReturn400() throws Exception {
            // Act & Assert
            mockMvc.perform(get(URL))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("organizationId is required"));
            mockMvc.perform(get(URL).param("organizationId", "abc")).andExpect(status().isBadRequest());
            verifyNoInteractions(dashboardService);
        }

        @Test
        @DisplayName("When a date is not yyyy-MM-dd, then return 400 without calling the service")
        void whenBadDate_thenReturn400() throws Exception {
            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "42").param("fromDate", "01/10/2026")
                            .param("toDate", "2026-10-31"))
                    .andExpect(status().isBadRequest());
            verifyNoInteractions(dashboardService);
        }

        @Test
        @DisplayName("When the service rejects the input, then return 400 with its message")
        void whenServiceRejectsInput_thenReturn400() throws Exception {
            // Arrange
            givenCurrentUser();
            when(dashboardService.getDashboard(eq(7L), eq(42L), eq(OCT_31), eq(OCT_1), any()))
                    .thenThrow(new IllegalArgumentException("fromDate must not be after toDate"));

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "42")
                            .param("fromDate", "2026-10-31").param("toDate", "2026-10-01"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("fromDate must not be after toDate"));
        }

        @Test
        @DisplayName("When the user is not a member, then return 404 without any card")
        void whenNotMember_thenReturn404() throws Exception {
            // Arrange
            givenCurrentUser();
            when(dashboardService.getDashboard(eq(7L), eq(9L), isNull(), isNull(), any()))
                    .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "9"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value("Organization not found"))
                    .andExpect(jsonPath("$.applicationPipeline").doesNotExist());
        }

        @Test
        @DisplayName("When no organization card can be loaded, then return 503 with the generic message")
        void whenUnavailable_thenReturn503() throws Exception {
            // Arrange
            givenCurrentUser();
            when(dashboardService.getDashboard(eq(7L), eq(42L), isNull(), isNull(), any()))
                    .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                            "The lender dashboard is temporarily unavailable"));

            // Act & Assert
            mockMvc.perform(get(URL).param("organizationId", "42"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.message").value("The lender dashboard is temporarily unavailable"));
        }
    }
}
