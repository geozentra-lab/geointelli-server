package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.LenderApplicationPipelineCardDTO;
import com.geointelli.ai.property.service.dto.LenderApprovedFundedCardDTO;
import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO;
import com.geointelli.ai.property.service.dto.LenderDashboardDTO;
import com.geointelli.ai.property.service.dto.MortgageCalculationRequest;
import com.geointelli.ai.property.service.dto.MortgageContextCardDTO;
import com.geointelli.ai.property.service.entity.LenderOrganization;
import com.geointelli.ai.property.service.service.LenderApplicationPipelineCardService;
import com.geointelli.ai.property.service.service.LenderApprovedFundedService;
import com.geointelli.ai.property.service.service.LenderCollateralExposureCardService;
import com.geointelli.ai.property.service.service.LenderDashboardMortgageContextService;
import com.geointelli.ai.property.service.service.LenderOrganizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

/**
 * SCRUM-117: the composed lender dashboard checks the input and the membership before any card, passes the same
 * organization and period to every card, and turns a failing card into an ERROR card with null figures, never 0.
 */
public class LenderDashboardServiceImplTest {

    private static final Long USER_ID = 7L;
    private static final Long ORG_ID = 42L;
    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");
    private static final LocalDate FROM = LocalDate.of(2026, 10, 1);
    private static final LocalDate TO = LocalDate.of(2026, 10, 31);
    private static final LenderApprovedFundedCardDTO.Period PERIOD =
            new LenderApprovedFundedCardDTO.Period(FROM, TO, LenderApprovedFundedCardDTO.TIME_ZONE);

    LenderOrganizationService organizations = mock(LenderOrganizationService.class);
    LenderApplicationPipelineCardService pipelineService = mock(LenderApplicationPipelineCardService.class);
    LenderApprovedFundedService approvedFundedService = mock(LenderApprovedFundedService.class);
    LenderCollateralExposureCardService collateralService = mock(LenderCollateralExposureCardService.class);
    LenderDashboardMortgageContextService mortgageService = mock(LenderDashboardMortgageContextService.class);

    LenderDashboardServiceImpl lenderDashboardService = new LenderDashboardServiceImpl(organizations, pipelineService,
            approvedFundedService, collateralService, mortgageService, Clock.fixed(NOW, ZoneOffset.UTC));

    LenderApplicationPipelineCardDTO pipelineCard = pipelineCard(LenderApplicationPipelineCardDTO.STATUS_OK, 3L);
    LenderApprovedFundedCardDTO approvedFundedCard = approvedFundedCard(LenderApprovedFundedCardDTO.STATUS_OK);
    LenderCollateralExposureCardDTO collateralCard = collateralCard(LenderCollateralExposureCardDTO.STATUS_OK, 3L);
    MortgageContextCardDTO mortgageCard = mortgageCard(MortgageContextCardDTO.STATUS_UNAVAILABLE);

    private static LenderApplicationPipelineCardDTO pipelineCard(String status, long total) {
        return new LenderApplicationPipelineCardDTO(ORG_ID, status, null, NOW, null, total, List.of(), "note");
    }

    private static LenderApprovedFundedCardDTO approvedFundedCard(String status) {
        return new LenderApprovedFundedCardDTO(ORG_ID, "USD", status, null, NOW, PERIOD,
                new LenderApprovedFundedCardDTO.AmountTotal(2, new BigDecimal("370000.00")),
                new LenderApprovedFundedCardDTO.AmountTotal(1, new BigDecimal("270000.00")), List.of(), "note");
    }

    private static LenderCollateralExposureCardDTO collateralCard(String status, long total) {
        return new LenderCollateralExposureCardDTO(ORG_ID, status, null, NOW, List.of(), total, 3, 0, false, "USD",
                null, null, null, "note", LenderCollateralAnalysisDTO.DISCLAIMER);
    }

    private static MortgageContextCardDTO mortgageCard(String status) {
        return new MortgageContextCardDTO(MortgageContextCardDTO.SCOPE_SUPPLIED_INPUTS,
                LocalDateTime.ofInstant(NOW, ZoneOffset.UTC), status, null, null, null);
    }

    private static LenderOrganization organization() {
        LenderOrganization organization = new LenderOrganization();
        organization.setId(ORG_ID);
        organization.setName("Sunshine Lending");
        return organization;
    }

    @BeforeEach
    void setUp() {
        when(approvedFundedService.resolvePeriod(FROM, TO)).thenReturn(PERIOD);
        when(organizations.requireAccess(USER_ID, ORG_ID, false)).thenReturn(organization());
        when(mortgageService.getMortgageContextCard(any())).thenReturn(mortgageCard);
    }

    /** Every organization card service of organization 42 returns its card. */
    private void givenCards() {
        when(pipelineService.getCard(USER_ID, ORG_ID)).thenReturn(pipelineCard);
        when(approvedFundedService.getCard(USER_ID, ORG_ID, FROM, TO)).thenReturn(approvedFundedCard);
        when(collateralService.getCard(USER_ID, ORG_ID)).thenReturn(collateralCard);
    }

    private LenderDashboardDTO dashboard() {
        return lenderDashboardService.getDashboard(USER_ID, ORG_ID, FROM, TO, null);
    }

    private void verifyNoCardLoaded() {
        verifyNoInteractions(pipelineService, collateralService);
        verify(approvedFundedService, never()).getCard(any(), any(), any(), any());
    }

    @Nested
    @DisplayName("Test Get Dashboard")
    class GetDashboard {

        @Test
        @DisplayName("When every card loads, then return the four cards of the organization with status OK")
        void whenEveryCardLoads_thenReturnOk() {
            // Arrange
            givenCards();

            // Act
            LenderDashboardDTO dashboard = dashboard();

            // Assert
            assertEquals(LenderDashboardDTO.STATUS_OK, dashboard.getStatus());
            assertEquals(ORG_ID, dashboard.getOrganizationId());
            assertEquals("Sunshine Lending", dashboard.getOrganizationName());
            assertEquals(NOW, dashboard.getGeneratedAt());
            assertEquals(PERIOD, dashboard.getPeriod());
            assertEquals(List.of(), dashboard.getFailedCards());
            assertSame(pipelineCard, dashboard.getApplicationPipeline());
            assertSame(approvedFundedCard, dashboard.getApprovedFunded());
            assertSame(collateralCard, dashboard.getCollateralExposure());
            assertSame(mortgageCard, dashboard.getMortgageContext());
            assertEquals(LenderDashboardServiceImpl.NOTE, dashboard.getNote());
        }

        @Test
        @DisplayName("When the dashboard is built, then every card gets the same organization and the resolved period")
        void whenBuilt_thenSameScopeAndPeriod() {
            // Arrange
            givenCards();
            MortgageCalculationRequest inputs = new MortgageCalculationRequest(new BigDecimal("400000"),
                    new BigDecimal("80000"), new BigDecimal("6.5"), 30, null, null, null);

            // Act
            lenderDashboardService.getDashboard(USER_ID, ORG_ID, FROM, TO, inputs);

            // Assert
            verify(organizations).requireAccess(USER_ID, ORG_ID, false);
            verify(pipelineService).getCard(USER_ID, ORG_ID);
            verify(approvedFundedService).getCard(USER_ID, ORG_ID, FROM, TO);
            verify(collateralService).getCard(USER_ID, ORG_ID);
            verify(mortgageService).getMortgageContextCard(inputs);
        }

        @Test
        @DisplayName("When no date is given, then the card gets the default period resolved once")
        void whenNoDates_thenDefaultPeriodPassedToCard() {
            // Arrange
            LenderApprovedFundedCardDTO.Period december = new LenderApprovedFundedCardDTO.Period(
                    LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), LenderApprovedFundedCardDTO.TIME_ZONE);
            when(approvedFundedService.resolvePeriod(null, null)).thenReturn(december);
            givenCards();
            when(approvedFundedService.getCard(USER_ID, ORG_ID, december.fromDate(), december.toDate()))
                    .thenReturn(approvedFundedCard);

            // Act
            LenderDashboardDTO dashboard = lenderDashboardService.getDashboard(USER_ID, ORG_ID, null, null, null);

            // Assert
            assertEquals(december, dashboard.getPeriod());
            verify(approvedFundedService).getCard(USER_ID, ORG_ID, december.fromDate(), december.toDate());
        }

        @Test
        @DisplayName("When the three organization cards are EMPTY and no mortgage input is given, then status EMPTY")
        void whenEveryCardEmpty_thenEmpty() {
            // Arrange
            when(pipelineService.getCard(USER_ID, ORG_ID))
                    .thenReturn(pipelineCard(LenderApplicationPipelineCardDTO.STATUS_EMPTY, 0L));
            when(approvedFundedService.getCard(USER_ID, ORG_ID, FROM, TO))
                    .thenReturn(approvedFundedCard(LenderApprovedFundedCardDTO.STATUS_EMPTY));
            when(collateralService.getCard(USER_ID, ORG_ID))
                    .thenReturn(collateralCard(LenderCollateralExposureCardDTO.STATUS_EMPTY, 0L));

            // Act
            LenderDashboardDTO dashboard = dashboard();

            // Assert
            assertEquals(LenderDashboardDTO.STATUS_EMPTY, dashboard.getStatus());
            assertEquals(List.of(), dashboard.getFailedCards());
        }

        @Test
        @DisplayName("When the organization cards are EMPTY but a mortgage is calculated, then status OK")
        void whenOnlyMortgage_thenOk() {
            // Arrange
            when(pipelineService.getCard(USER_ID, ORG_ID))
                    .thenReturn(pipelineCard(LenderApplicationPipelineCardDTO.STATUS_EMPTY, 0L));
            when(approvedFundedService.getCard(USER_ID, ORG_ID, FROM, TO))
                    .thenReturn(approvedFundedCard(LenderApprovedFundedCardDTO.STATUS_EMPTY));
            when(collateralService.getCard(USER_ID, ORG_ID))
                    .thenReturn(collateralCard(LenderCollateralExposureCardDTO.STATUS_EMPTY, 0L));
            when(mortgageService.getMortgageContextCard(any()))
                    .thenReturn(mortgageCard(MortgageContextCardDTO.STATUS_OK));

            // Act & Assert
            assertEquals(LenderDashboardDTO.STATUS_OK, dashboard().getStatus());
        }
    }

    @Nested
    @DisplayName("Test Partial Failures")
    class PartialFailures {

        @Test
        @DisplayName("When the pipeline card fails, then it is ERROR with a null total, the others are kept, PARTIAL")
        void whenPipelineFails_thenErrorCardWithNullTotal() {
            // Arrange
            givenCards();
            when(pipelineService.getCard(USER_ID, ORG_ID)).thenThrow(new RuntimeException("SELECT failed"));

            // Act
            LenderDashboardDTO dashboard = dashboard();

            // Assert
            assertEquals(LenderDashboardDTO.STATUS_PARTIAL, dashboard.getStatus());
            assertEquals(List.of(LenderDashboardDTO.CARD_APPLICATION_PIPELINE), dashboard.getFailedCards());
            LenderApplicationPipelineCardDTO card = dashboard.getApplicationPipeline();
            assertEquals(LenderApplicationPipelineCardDTO.STATUS_ERROR, card.status());
            assertEquals(LenderDashboardServiceImpl.CARD_ERROR, card.error());
            assertEquals(ORG_ID, card.organizationId());
            assertEquals(NOW, card.generatedAt());
            assertNull(card.totalApplications());
            assertNull(card.stages());
            assertNull(card.reportingPeriod());
            assertSame(approvedFundedCard, dashboard.getApprovedFunded());
            assertSame(collateralCard, dashboard.getCollateralExposure());
        }

        @Test
        @DisplayName("When the approved and funded card fails, then it is ERROR with the period and null totals")
        void whenApprovedFundedFails_thenErrorCardWithNullTotals() {
            // Arrange
            givenCards();
            when(approvedFundedService.getCard(USER_ID, ORG_ID, FROM, TO)).thenThrow(new RuntimeException("boom"));

            // Act
            LenderDashboardDTO dashboard = dashboard();

            // Assert
            assertEquals(LenderDashboardDTO.STATUS_PARTIAL, dashboard.getStatus());
            assertEquals(List.of(LenderDashboardDTO.CARD_APPROVED_FUNDED), dashboard.getFailedCards());
            LenderApprovedFundedCardDTO card = dashboard.getApprovedFunded();
            assertEquals(LenderApprovedFundedCardDTO.STATUS_ERROR, card.status());
            assertEquals(LenderDashboardServiceImpl.CARD_ERROR, card.error());
            assertEquals(PERIOD, card.period());
            assertNull(card.approved());
            assertNull(card.funded());
            assertNull(card.fundedLoanMix());
            assertSame(pipelineCard, dashboard.getApplicationPipeline());
        }

        @Test
        @DisplayName("When the collateral card fails, then it is ERROR with null counts and keeps the disclaimer")
        void whenCollateralFails_thenErrorCardWithNullCounts() {
            // Arrange
            givenCards();
            when(collateralService.getCard(USER_ID, ORG_ID)).thenThrow(new RuntimeException("boom"));

            // Act
            LenderDashboardDTO dashboard = dashboard();

            // Assert
            assertEquals(List.of(LenderDashboardDTO.CARD_COLLATERAL_EXPOSURE), dashboard.getFailedCards());
            LenderCollateralExposureCardDTO card = dashboard.getCollateralExposure();
            assertEquals(LenderCollateralExposureCardDTO.STATUS_ERROR, card.status());
            assertEquals(LenderDashboardServiceImpl.CARD_ERROR, card.error());
            assertNull(card.totalApplications());
            assertNull(card.analyzedApplications());
            assertNull(card.failedApplications());
            assertNull(card.truncated());
            assertNull(card.collateral());
            assertNull(card.geography());
            assertNull(card.riskSummary());
            assertEquals(LenderCollateralAnalysisDTO.DISCLAIMER, card.disclaimer());
        }

        @Test
        @DisplayName("When the collateral card itself returns ERROR, then it is kept as returned and listed as failed")
        void whenCollateralReturnsError_thenListed() {
            // Arrange
            givenCards();
            LenderCollateralExposureCardDTO allFailed =
                    collateralCard(LenderCollateralExposureCardDTO.STATUS_ERROR, 2L);
            when(collateralService.getCard(USER_ID, ORG_ID)).thenReturn(allFailed);

            // Act
            LenderDashboardDTO dashboard = dashboard();

            // Assert
            assertEquals(LenderDashboardDTO.STATUS_PARTIAL, dashboard.getStatus());
            assertEquals(List.of(LenderDashboardDTO.CARD_COLLATERAL_EXPOSURE), dashboard.getFailedCards());
            assertSame(allFailed, dashboard.getCollateralExposure());
        }

        @Test
        @DisplayName("When the mortgage card fails for another reason than its input, then it is ERROR, PARTIAL")
        void whenMortgageFails_thenErrorCard() {
            // Arrange
            givenCards();
            when(mortgageService.getMortgageContextCard(any())).thenThrow(new IllegalStateException("boom"));

            // Act
            LenderDashboardDTO dashboard = dashboard();

            // Assert
            assertEquals(LenderDashboardDTO.STATUS_PARTIAL, dashboard.getStatus());
            assertEquals(List.of(LenderDashboardDTO.CARD_MORTGAGE_CONTEXT), dashboard.getFailedCards());
            MortgageContextCardDTO card = dashboard.getMortgageContext();
            assertEquals(MortgageContextCardDTO.STATUS_ERROR, card.status());
            assertEquals(LenderDashboardServiceImpl.CARD_ERROR, card.error());
            assertNull(card.assumptions());
            assertNull(card.mortgage());
        }

        @Test
        @DisplayName("When two organization cards fail, then the third is kept and the dashboard is PARTIAL")
        void whenTwoFail_thenPartial() {
            // Arrange
            givenCards();
            when(pipelineService.getCard(USER_ID, ORG_ID)).thenThrow(new RuntimeException("boom"));
            when(collateralService.getCard(USER_ID, ORG_ID)).thenThrow(new RuntimeException("boom"));

            // Act
            LenderDashboardDTO dashboard = dashboard();

            // Assert
            assertEquals(LenderDashboardDTO.STATUS_PARTIAL, dashboard.getStatus());
            assertEquals(List.of(LenderDashboardDTO.CARD_APPLICATION_PIPELINE,
                    LenderDashboardDTO.CARD_COLLATERAL_EXPOSURE), dashboard.getFailedCards());
            assertSame(approvedFundedCard, dashboard.getApprovedFunded());
        }

        @Test
        @DisplayName("When the three organization cards fail, then 503 with a generic message")
        void whenAllOrganizationCardsFail_then503() {
            // Arrange
            when(pipelineService.getCard(USER_ID, ORG_ID)).thenThrow(new RuntimeException("SELECT failed"));
            when(approvedFundedService.getCard(USER_ID, ORG_ID, FROM, TO)).thenThrow(new RuntimeException("boom"));
            when(collateralService.getCard(USER_ID, ORG_ID)).thenThrow(new RuntimeException("boom"));

            // Act
            ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> dashboard());

            // Assert
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
            assertEquals(LenderDashboardServiceImpl.UNAVAILABLE, ex.getReason());
        }
    }

    @Nested
    @DisplayName("Test Input And Scope")
    class InputAndScope {

        @Test
        @DisplayName("When organizationId is missing or not positive, then IllegalArgumentException and no card")
        void whenOrganizationInvalid_thenThrowBeforeAnyCard() {
            // Act & Assert
            assertThrows(IllegalArgumentException.class,
                    () -> lenderDashboardService.getDashboard(USER_ID, null, FROM, TO, null));
            assertThrows(IllegalArgumentException.class,
                    () -> lenderDashboardService.getDashboard(USER_ID, 0L, FROM, TO, null));
            assertThrows(IllegalArgumentException.class,
                    () -> lenderDashboardService.getDashboard(USER_ID, -1L, FROM, TO, null));
            verify(organizations, never()).requireAccess(any(), any(), anyBoolean());
            verifyNoCardLoaded();
        }

        @Test
        @DisplayName("When the period is invalid, then IllegalArgumentException before the membership check")
        void whenPeriodInvalid_thenThrowBeforeMembership() {
            // Arrange
            when(approvedFundedService.resolvePeriod(FROM, null))
                    .thenThrow(new IllegalArgumentException("fromDate and toDate must be given together"));

            // Act
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> lenderDashboardService.getDashboard(USER_ID, ORG_ID, FROM, null, null));

            // Assert
            assertEquals("fromDate and toDate must be given together", ex.getMessage());
            verify(organizations, never()).requireAccess(any(), any(), anyBoolean());
            verifyNoCardLoaded();
        }

        @Test
        @DisplayName("When the mortgage inputs are invalid, then IllegalArgumentException (400), not an ERROR card")
        void whenMortgageInputsInvalid_thenThrow() {
            // Arrange
            when(mortgageService.getMortgageContextCard(any()))
                    .thenThrow(new IllegalArgumentException("downPayment: must not be null"));

            // Act
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> dashboard());

            // Assert
            assertEquals("downPayment: must not be null", ex.getMessage());
            verify(organizations, never()).requireAccess(any(), any(), anyBoolean());
            verifyNoCardLoaded();
        }

        @Test
        @DisplayName("When the user is not a member, then the 404 is thrown and no card is loaded")
        void whenNotMember_thenNotFoundAndNoCard() {
            // Arrange
            when(organizations.requireAccess(USER_ID, 9L, false))
                    .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));

            // Act
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> lenderDashboardService.getDashboard(USER_ID, 9L, FROM, TO, null));

            // Assert
            assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
            verifyNoCardLoaded();
        }

        @Test
        @DisplayName("The dashboard is not transactional, so one failing card cannot roll back the others")
        void notTransactional() throws NoSuchMethodException {
            // Arrange
            Method method = LenderDashboardServiceImpl.class.getMethod("getDashboard", Long.class, Long.class,
                    LocalDate.class, LocalDate.class, MortgageCalculationRequest.class);

            // Act & Assert
            assertFalse(AnnotatedElementUtils.hasAnnotation(LenderDashboardServiceImpl.class, Transactional.class));
            assertFalse(AnnotatedElementUtils.hasAnnotation(method, Transactional.class));
        }
    }
}
