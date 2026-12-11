package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.LenderApplicationPipelineCardDTO;
import com.geointelli.ai.property.service.dto.LenderApprovedFundedCardDTO;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO;
import com.geointelli.ai.property.service.dto.LenderDashboardDTO;
import com.geointelli.ai.property.service.dto.MortgageContextCardDTO;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.LenderApplicationPipelineCardService;
import com.geointelli.ai.property.service.service.LenderApprovedFundedService;
import com.geointelli.ai.property.service.service.LenderCollateralExposureCardService;
import com.geointelli.ai.property.service.service.LenderDashboardMortgageContextService;
import com.geointelli.ai.property.service.service.LenderDashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.geointelli.ai.property.service.dto.MortgageCalculationRequest;

import java.time.LocalDate;

/**
 * Bank or lender dashboard (SCRUM-87). Each card has its own endpoint so it can be verified alone;
 * {@code GET /api/dashboards/lender} returns the four cards together (SCRUM-117).
 */
@RestController
@RequestMapping("/api/dashboards/lender")
@RequiredArgsConstructor
@Tag(name = "Lender dashboard", description = "Cards of the bank or lender dashboard.")
public class LenderDashboardController {

    private final LenderDashboardMortgageContextService mortgageContextService;
    private final LenderApprovedFundedService approvedFundedService;
    private final LenderApplicationPipelineCardService applicationPipelineService;
    private final LenderCollateralExposureCardService collateralExposureService;
    private final LenderDashboardService dashboardService;
    private final CurrentUserService currentUser;

    /**
     * Mortgage context card: the mortgage calculation for the supplied inputs.
     *
     * @param inputs price, downPayment, annualInterestRate (%), loanTermYears and optional
     *               annualPropertyTax, annualHomeInsurance, monthlyHoaFees as query parameters; all may be omitted
     * @return 200 with status OK, or UNAVAILABLE when no input is supplied; 400 if inputs are
     *         partial, out of range, not a number, or the down payment exceeds the price
     */
    @GetMapping("/mortgage-context")
    @Operation(summary = "Mortgage context card of the lender dashboard", description = "Reuses the mortgage "
            + "calculator on the supplied inputs and discloses the rate source and calculation date. "
            + "No live mortgage-rate feed is used. Without any input the card is UNAVAILABLE.")
    public ResponseEntity<MortgageContextCardDTO> mortgageContext(@ParameterObject MortgageCalculationRequest inputs) {
        return ResponseEntity.ok(mortgageContextService.getMortgageContextCard(inputs));
    }


    /**
     * Approved, funded and loan-mix card: recorded application amounts of one organization over a period.
     *
     * @param organizationId organization the current user belongs to
     * @param fromDate       first day (UTC, included); give both dates or none for the current month
     * @param toDate         last day (UTC, included)
     * @return 200 with the card (EMPTY without approved or funded applications); 400 if organizationId is missing
     *         or not positive, a date is not yyyy-MM-dd or outside 1900-01-01 to 9999-12-31, only one date is given
     *         or fromDate is after toDate; 401
     *         without a bearer token; 404 if the organization is missing or the user is not a member
     */
    @GetMapping("/approved-funded")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Approved, funded and loan-mix card of the lender dashboard", description = "Recorded USD "
            + "applications of organizationId (membership required). approved = approvedAmount of applications approved "
            + "in the period (approvedAt) and still APPROVED or FUNDED; funded = fundedAmount of FUNDED applications "
            + "funded in the period (fundedAt). fundedLoanMix splits the funded applications by loan type, every type "
            + "listed and UNKNOWN when none was recorded. Dates are UTC days from 1900-01-01 to 9999-12-31, both "
            + "included; without dates the current month is used.")
    public ResponseEntity<LenderApprovedFundedCardDTO> approvedFunded(
            @RequestParam Long organizationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        Long actor = currentUser.getCurrentUserEntity().getId();
        return ResponseEntity.ok(approvedFundedService.getCard(actor, organizationId, fromDate, toDate));
    }

    /**
     * Application pipeline card: number of the organization's recorded applications in each stage right now.
     *
     * @param organizationId organization the current user belongs to
     * @return 200 with every stage, 0 included (EMPTY without applications); 400 if organizationId is missing,
     *         not a number or not positive; 401 without a bearer token; 404 if the organization is missing or the
     *         user is not a member
     */
    @GetMapping("/application-pipeline")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Application pipeline card of the lender dashboard", description = "Counts the recorded "
            + "applications of organizationId (membership required) by their current stage: DRAFT, SUBMITTED, "
            + "UNDER_REVIEW, APPROVED, FUNDED, REJECTED and WITHDRAWN, 0 included. Reporting period: a snapshot "
            + "at generatedAt (CURRENT_STATUS), not filtered by date; each application is counted once, in its "
            + "current stage.")
    public ResponseEntity<LenderApplicationPipelineCardDTO> applicationPipeline(@RequestParam Long organizationId) {
        Long actor = currentUser.getCurrentUserEntity().getId();
        return ResponseEntity.ok(applicationPipelineService.getCard(actor, organizationId));
    }

    /**
     * Collateral and geographic exposure card: the collateral analysis of the organization's applications in
     * progress, added up.
     *
     * @param organizationId organization the current user belongs to
     * @return 200 with the card (EMPTY without applications in progress); 400 if organizationId is missing, not a
     *         number or not positive; 401 without a bearer token; 403 without the lender role; 404 if the
     *         organization is missing or the user is not a member
     */
    @GetMapping("/collateral-exposure")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Collateral and geographic exposure card of the lender dashboard", description = "Adds up "
            + "the collateral analysis of the applications of organizationId (membership required) in DRAFT, "
            + "SUBMITTED, UNDER_REVIEW, APPROVED or FUNDED, the most recent 200 at most: LTV of the applications "
            + "with a value, why the others have none, applications and loan amount by county, coverage of the risk "
            + "sources, FEMA flood zone and National Risk Index rating as published. Missing data is counted apart, "
            + "never as 0 or low risk. Informational only; not a credit decision or approval.")
    public ResponseEntity<LenderCollateralExposureCardDTO> collateralExposure(@RequestParam Long organizationId) {
        Long actor = currentUser.getCurrentUserEntity().getId();
        return ResponseEntity.ok(collateralExposureService.getCard(actor, organizationId));
    }

    /**
     * Composed lender dashboard: the four cards of one organization in one response.
     *
     * @param organizationId organization the current user belongs to
     * @param fromDate       first day of the approved and funded card (UTC, included); both dates or none for the
     *                       current month
     * @param toDate         last day of the approved and funded card (UTC, included)
     * @param mortgageInputs optional inputs of the mortgage context card, as for /mortgage-context
     * @return 200 with the dashboard (OK, EMPTY or PARTIAL); 400 if organizationId is missing, not a number or not
     *         positive, the period is invalid or the mortgage inputs are partial or out of range; 401 without a
     *         bearer token; 403 without the lender role; 404 if the organization is missing or the user is not a
     *         member; 503 if none of the three organization cards could be loaded
     */
    @GetMapping
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Composed lender dashboard", description = "The four lender cards for organizationId "
            + "(membership required), each as returned by its own endpoint: applicationPipeline, approvedFunded "
            + "(over fromDate..toDate, the current UTC month without dates), collateralExposure and mortgageContext "
            + "(for the mortgage inputs given, UNAVAILABLE without any). The input and the membership are checked "
            + "before any card is loaded. A card that cannot be loaded has status ERROR and null figures, never 0, "
            + "and is listed in failedCards; the dashboard is then PARTIAL and the other cards are kept. 503 when "
            + "none of the three organization cards can be loaded.")
    public ResponseEntity<LenderDashboardDTO> dashboard(
            @RequestParam Long organizationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @ParameterObject MortgageCalculationRequest mortgageInputs) {
        Long actor = currentUser.getCurrentUserEntity().getId();
        return ResponseEntity.ok(dashboardService.getDashboard(actor, organizationId, fromDate, toDate,
                mortgageInputs));
    }
}
