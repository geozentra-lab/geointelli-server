package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.LenderDashboardDTO;
import com.geointelli.ai.property.service.dto.MortgageCalculationRequest;

import java.time.LocalDate;

/**
 * Composed lender dashboard (SCRUM-117): calls the application pipeline, approved and funded, collateral exposure and
 * mortgage context card services for one organization and returns their cards together. Nothing is recalculated and
 * nothing is changed.
 */
public interface LenderDashboardService {

    /**
     * Builds the dashboard of one organization the current user belongs to.
     * <p>
     * The input is checked first, then the membership; either failure stops the request before any card is loaded.
     * Each card is then loaded on its own: a card that fails is returned with status ERROR, null figures and a generic
     * message, and is listed in failedCards; the other cards are kept.
     *
     * @param actor          ID of the current user
     * @param organizationId organization whose cards are built
     * @param fromDate       first day of the approved and funded card (UTC, included); with toDate, or both null for
     *                       the current month
     * @param toDate         last day of the approved and funded card (UTC, included)
     * @param mortgageInputs inputs of the mortgage context card; may be null or empty (card UNAVAILABLE)
     * @return the dashboard, with status OK, EMPTY or PARTIAL
     * @throws IllegalArgumentException if organizationId is missing or not positive, the period is invalid, or the
     *         mortgage inputs are partial or out of range (400)
     * @throws org.springframework.web.server.ResponseStatusException 401 without a user, 404 if the organization does
     *         not exist or the user is not a member, 503 if none of the three organization cards could be loaded
     */
    LenderDashboardDTO getDashboard(Long actor, Long organizationId, LocalDate fromDate, LocalDate toDate,
                                    MortgageCalculationRequest mortgageInputs);
}
