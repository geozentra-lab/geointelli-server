package com.geointelli.ai.property.service.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO;
import com.geointelli.ai.property.service.service.RealtorDashboardMarketContextService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * Realtor dashboard, market-context card (SCRUM-111). One class per card so that the sibling cards and the composed
 * GET /api/dashboards/realtor (SCRUM-112) can be added without touching this file. Scope is the bearer-token user.
 */
@RestController
@RequestMapping("/api/dashboards/realtor")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Realtor dashboard", description = "Cards of the realtor dashboard, read as the current user. "
    + "Missing identity 401; invalid input 400.")
public class RealtorDashboardMarketContextController {
    private final RealtorDashboardMarketContextService service;

    /**
     * Market-context card of the current user's open deals and leads.
     *
     * @param propertyId one property of those deals and leads; the first ones when omitted
     * @param limit maximum number of properties, 1 to 5
     * @return the card, OK or UNAVAILABLE; 400 for an invalid parameter; 401 without a bearer token; 403 without the
     *         realtor or admin role; 404 if {@code propertyId} is in none of the caller's open deals and leads
     */
    @GetMapping("/market-context")
    @Operation(summary = "Market and comparable context card",
        description = "Properties of the current user's open deals, then open leads, newest first, at most limit (1-5, "
            + "default 3), or only propertyId. Each one gives the state of its comparable sales with a link to them, "
            + "and the county whose market summary is in markets. Missing evidence is named (NO_COUNTY, "
            + "MARKET_NOT_SUPPORTED, NO_MARKET_DATA, INSUFFICIENT_DATA), never replaced by zero. Market periods and the "
            + "comparable sale window keep their own dates and are never combined. The reads share a time budget (10 s "
            + "by default): a market or comparables not read in it, or stopped by a temporary database error, is "
            + "UNAVAILABLE (TIME_BUDGET_EXCEEDED, TIMED_OUT or TEMPORARY_ERROR) and the rest is kept. UNAVAILABLE "
            + "(NO_ACTIVE_PROPERTY) when no open deal or lead has a property. A propertyId that is in none of my open "
            + "deals and leads is a 404.")
    public RealtorMarketContextCardDTO marketContext(
            @RequestParam(required = false) Long propertyId,
            @RequestParam(defaultValue = "" + RealtorDashboardMarketContextService.DEFAULT_LIMIT) int limit) {
        return service.getMarketContextCard(propertyId, limit);
    }
}
