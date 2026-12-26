package com.geointelli.ai.property.service.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.geointelli.ai.property.service.dto.AlertMonitoringStatusDTO;
import com.geointelli.ai.property.service.service.AlertMonitoringService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

/**
 * Owner-only visibility and manual scheduling for background alert evaluation.
 */
@RestController
@RequestMapping("/api/alerts")
@SecurityRequirement(name = "bearerAuth")
public class AlertMonitoringController {
    private final AlertMonitoringService service;

    public AlertMonitoringController(AlertMonitoringService service) {
        this.service = service;
    }

    @GetMapping("/{id}/monitoring")
    @Operation(summary = "Get alert monitoring progress", description = "The first complete scan establishes a silent baseline. Progress is scannedMatches of totalMatches (counted once when a check starts). firstRun is true while the check only records the current properties and notifies nothing; note then says so in one sentence for the user. A search matching more than alerts.max-matches properties (10,000 by default) is not scanned: status BLOCKED, lastErrorCode SEARCH_TOO_BROAD, totalMatches null, and note explains it; it is checked again at the next cadence or as soon as the search or the alert is edited. NEW_MATCH scans matching IDs; VALUATION_CHANGED compares frozen published versions for a property or saved search. Unsupported/missing values are silently rebaselined. Daily/weekly intervals run from completion in UTC. Listing-price monitoring remains BLOCKED until actual listing data is integrated.")
    public AlertMonitoringStatusDTO status(@PathVariable Long id) {
        return service.status(id);
    }

    @PostMapping("/{id}/evaluate")
    @Operation(summary = "Schedule an alert evaluation now", description = "Returns 202 without waiting. Requires enabled monitoring and an unpaused NEW_MATCH or VALUATION_CHANGED rule. No request body. Valuation comparisons use persisted observation cursors and exact percentage thresholds; retries do not repeat published-version events.")
    public ResponseEntity<Void> evaluate(@PathVariable Long id) {
        service.evaluate(id);
        return ResponseEntity.accepted().build();
    }
}
