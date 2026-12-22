package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.AffordabilityCalculationRequest;
import com.geointelli.ai.property.service.dto.UserDashboardDTO;
import com.geointelli.ai.property.service.service.UserDashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Composed normal-user dashboard (SCRUM-84 / SCRUM-102): every card in one response, for any signed-in account. The
 * cards keep their own endpoints under {@code /api/dashboards/user}.
 */
@RestController
@RequestMapping("/api/dashboards/user")
@RequiredArgsConstructor
@Tag(name = "User dashboard", description = "Bearer token identifies the user; every card shows that user's data only.")
@SecurityRequirement(name = "bearerAuth")
public class UserDashboardComposedController {

    private final UserDashboardService userDashboardService;

    /**
     * Returns the dashboard of the current user.
     *
     * @param limit    maximum number of items in each list, 1 to {@value UserDashboardService#MAX_LIMIT}, default
     *                 {@value UserDashboardService#DEFAULT_LIMIT}
     * @param countyId one of the caller's saved target counties; the first one when omitted
     * @param inputs   inputs of the affordability card, as query parameters; all may be omitted
     * @return 200 with the dashboard, OK or PARTIAL; 400 if a parameter is invalid; 401 without a bearer token; 404 if
     *         {@code countyId} is not one of the caller's saved target counties; 503 if no stored data can be read
     */
    @GetMapping
    @Operation(summary = "My dashboard, every card in one response", description = "Favorites, saved searches, alert "
            + "rules, recommendations, affordability, target market and recent activity, each as returned by its own "
            + "endpoint. A card that could not be loaded has status ERROR with a generic error and is named in "
            + "failedCards (status PARTIAL); recommendations, which has no ERROR status, is null instead. The other "
            + "cards are kept. A user without data gets empty lists. Affordability is INCOMPLETE until every required "
            + "input is given: no salary, debt, rate or HOA value is assumed. The user is resolved from the bearer "
            + "token and no userId is accepted.")
    @ApiResponse(responseCode = "200", description = "Dashboard, status OK or PARTIAL")
    @ApiResponse(responseCode = "400", description = "Invalid limit, countyId or affordability input")
    @ApiResponse(responseCode = "401", description = "No valid bearer token")
    @ApiResponse(responseCode = "404", description = "countyId is not one of my saved target counties")
    @ApiResponse(responseCode = "503", description = "None of the cards that read stored data could be loaded")
    public ResponseEntity<UserDashboardDTO> dashboard(
            @Parameter(description = "Maximum number of items in each list, 1 to 20")
            @RequestParam(defaultValue = "" + UserDashboardService.DEFAULT_LIMIT) int limit,
            @Parameter(description = "One of my saved target counties; the first one when omitted")
            @RequestParam(required = false) Long countyId,
            @ParameterObject AffordabilityCalculationRequest inputs) {
        return ResponseEntity.ok(userDashboardService.getDashboard(limit, countyId, inputs));
    }
}
