package com.geointelli.ai.property.service.controller;

import java.net.URI;
import java.security.Principal;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.geointelli.ai.property.service.dto.ImportJobDTO;
import com.geointelli.ai.property.service.service.IngestionLaunchService;
import com.geointelli.ai.property.service.service.impl.RecordedSaleRules;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;

/**
 * Admin trigger of the monthly sale prices computed from our recorded sales (SCRUM-220). Under /api/admin/**, so
 * the admin realm role is required (SecurityConfig). The job is followed at {@code GET /api/ingestion/jobs/{id}} or
 * {@code GET /api/admin/import-jobs/{id}}.
 */
@RestController
@RequestMapping("/api/admin/market-evidence/recorded-sales")
@RequiredArgsConstructor
public class RecordedSalePriceController {

    private final IngestionLaunchService launchService;

    @Value("${market-evidence.recorded-sales.backfill-from:2015-01}")
    private String backfillFrom;

    @PostMapping("/refresh")
    @Operation(summary = "Recompute the monthly sale prices by ZIP and county from the recorded sales (admin)",
            description = "Queues a background job that reads the recorded sales of the months from..to, keeps the "
                    + "qualified residential ones (market/sale-qualification-codes.csv and the cleaning rules of "
                    + "docs/recorded-sale-prices.md), and replaces the SALE rows of source COUNTY_APPRAISER_SALES of "
                    + "those months in market_evidence_observations: one row per ZIP and month and per county and "
                    + "month with at least one qualified sale. Returns 202 with the job; its items list every "
                    + "exclusion count and every unmapped qualification code. 409 when a job of this kind is "
                    + "already queued or running.")
    public ResponseEntity<ImportJobDTO> refresh(
            @Parameter(description = "First month (yyyy-MM); default the configured backfill start, 2015-01",
                    example = "2015-01")
            @RequestParam(required = false) String from,
            @Parameter(description = "Last month (yyyy-MM), not after the current month; default the current month",
                    example = "2026-11")
            @RequestParam(required = false) String to,
            Principal principal) {
        YearMonth first = month("from", from == null || from.isBlank() ? backfillFrom : from);
        YearMonth last = to == null || to.isBlank() ? YearMonth.now(RecordedSaleRules.ZONE) : month("to", to);
        ImportJobDTO job = launchService.startRecordedSalePrices(first, last, principal == null ? null : principal.getName());
        return ResponseEntity.accepted().location(URI.create(SchoolAnalysisController.JOB_PATH + job.getId())).body(job);
    }

    private static YearMonth month(String name, String value) {
        try {
            return YearMonth.parse(value.trim());
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException(name + " must be a month as yyyy-MM, got '" + value + "'");
        }
    }
}
