package com.geointelli.ai.property.service.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.geointelli.ai.property.service.dto.TargetMarketCardDTO;
import com.geointelli.ai.property.service.service.UserDashboardTargetMarketService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;

/**
 * Target-market card of the normal-user dashboard (SCRUM-84 / SCRUM-100). Each dashboard card has
 * its own endpoint under {@code /api/dashboards/user} so it can be verified alone; the composed
 * {@code GET /api/dashboards/user} is added by SCRUM-102.
 */
@RestController
@RequestMapping("/api/dashboards/user")
@RequiredArgsConstructor
@Tag(name = "User dashboard", description = "Bearer token identifies the user; every card shows that user's data only.")
@SecurityRequirement(name = "bearerAuth")
public class UserDashboardTargetMarketController {
    private final UserDashboardTargetMarketService targetMarketService;

    /**
     * Target-market card: the market summary of a target county saved in the current user's preferences.
     *
     * @param countyId one of the caller's saved target counties; the first one when omitted
     * @return 200 with the card, OK or UNAVAILABLE; 400 if {@code countyId} is not a positive number; 401 without a
     *         bearer token; 404 if {@code countyId} is not one of the caller's saved target counties
     */
    @GetMapping("/target-market")
    @Operation(summary = "Target-market card of my dashboard", description = "Market summary of the first target "
        + "county saved through PUT /api/users/me/preferences, or of the saved county given by countyId, with the "
        + "market period and the newest day covered by the data. UNAVAILABLE, without any figure, when no target "
        + "county is saved (NO_TARGET_MARKET), the county has no FIPS code (MARKET_NOT_SUPPORTED) or no evidence "
        + "exists (NO_MARKET_DATA). Owner is resolved from the bearer token; a countyId that is not in my "
        + "preferences is a 404.")
    public ResponseEntity<TargetMarketCardDTO> targetMarket(@RequestParam(required = false) Long countyId) {
        return ResponseEntity.ok(targetMarketService.getTargetMarketCard(countyId));
    }
}
