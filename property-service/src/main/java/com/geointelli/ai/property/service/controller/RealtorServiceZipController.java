package com.geointelli.ai.property.service.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.geointelli.ai.property.service.dto.RealtorServiceZipsDTO;
import com.geointelli.ai.property.service.dto.RealtorServiceZipsRequest;
import com.geointelli.ai.property.service.dto.ServiceZipSuggestionsDTO;
import com.geointelli.ai.property.service.service.RealtorServiceZipService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** The current realtor's service ZIPs (SCRUM-251); the owner is the bearer token, never a body field. */
@RestController
@RequestMapping("/api/realtors/me/service-zips")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Realtor service ZIPs", description = "The ZIP codes a realtor works in, chosen by the realtor without "
    + "admin review (SCRUM-251). Realtor role only: no token 401, other roles 403. A ZIP is a Census ZIP area "
    + "(zcta_boundaries); PO-box-only ZIPs have none and cannot be chosen, and a state's ZIPs can be chosen once its "
    + "ZIP areas are loaded.")
public class RealtorServiceZipController {
    private final RealtorServiceZipService serviceZips;

    @GetMapping
    @Operation(summary = "List my service ZIPs", description = "In ZIP order, each with its state, the names of its "
        + "counties and active: true while I hold a VERIFIED, unexpired license in its state and my realtor role is "
        + "not revoked. A ZIP that does not count is kept and counts again after a renewal. Empty list when I chose "
        + "none.")
    public RealtorServiceZipsDTO mine() { return serviceZips.getMine(); }

    @GetMapping("/suggestions")
    @Operation(summary = "Suggest service ZIPs from my data", description = "Read only (SCRUM-253): nothing is "
        + "stored; add a suggestion with PUT /api/realtors/me/service-zips. Sources, in this order: the ZIPs of my "
        + "deals' properties (newest deal first, cancelled deals left out, source DEAL), the ZIP areas of my target "
        + "counties (profile order, source TARGET_COUNTY), then the ZIPs of my leads' properties (newest lead first, "
        + "lost leads left out, source LEAD). Only ZIPs in a state where I hold a VERIFIED, unexpired license, never "
        + "a ZIP already in my list, each ZIP once with its first source, at most 50. Empty list, not an error, when I "
        + "have no data or no valid license.")
    @ApiResponse(responseCode = "200", description = "The suggestions, possibly empty")
    public ServiceZipSuggestionsDTO suggestions() { return serviceZips.suggestMine(); }

    @PutMapping
    @Operation(summary = "Replace my service ZIPs", description = "The body is the whole new list: zips (five digits) "
        + "and optional counties (ids). A county adds every ZIP area whose county list contains the county's FIPS "
        + "code; those in a state where I hold no valid license are left out and listed in skipped, unless already "
        + "stored. Only additions are checked against my licenses: a ZIP I already have may be sent back whatever its "
        + "state's license (it stays, with active false while the license is missing), so I can keep, remove or "
        + "clear my ZIPs without a valid license. Repeats are stored once and kept ZIPs keep their date. An empty body "
        + "list clears my list.")
    @ApiResponse(responseCode = "200", description = "Stored; the answer is the new list and the skipped county ZIPs")
    @ApiResponse(responseCode = "400", description = "A ZIP that is not five digits, an added ZIP that is unknown "
        + "(no ZIP area loaded) or in a state where I hold no valid license, an unknown county, a county in such a "
        + "state or with no ZIP area loaded, or more than 50 ZIPs; the message names every invalid entry and why")
    @ApiResponse(responseCode = "409", description = "The request adds a ZIP or a county and I hold no VERIFIED, "
        + "unexpired realtor license")
    public RealtorServiceZipsDTO replace(@Valid @RequestBody RealtorServiceZipsRequest request) {
        return serviceZips.replaceMine(request);
    }
}
