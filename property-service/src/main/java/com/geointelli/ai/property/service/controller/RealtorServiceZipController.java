package com.geointelli.ai.property.service.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.geointelli.ai.property.service.dto.RealtorServiceZipsDTO;
import com.geointelli.ai.property.service.dto.RealtorServiceZipsRequest;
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
    + "(zcta_boundaries); PO-box-only ZIPs have none and cannot be chosen.")
public class RealtorServiceZipController {
    private final RealtorServiceZipService serviceZips;

    @GetMapping
    @Operation(summary = "List my service ZIPs", description = "In ZIP order, each with its state, the names of its "
        + "counties and active: true while I hold a VERIFIED, unexpired license in its state and my realtor role is "
        + "not revoked. A ZIP that does not count is kept and counts again after a renewal. Empty list when I chose "
        + "none.")
    public RealtorServiceZipsDTO mine() { return serviceZips.getMine(); }

    @PutMapping
    @Operation(summary = "Replace my service ZIPs", description = "The body is the whole new list: zips (five digits) "
        + "and optional counties (ids). A county adds every ZIP area whose county list contains the county's FIPS "
        + "code; those in a state where I hold no valid license are left out and listed in skipped. Repeats are "
        + "stored once and kept ZIPs keep their date. An empty body list clears my list.")
    @ApiResponse(responseCode = "200", description = "Stored; the answer is the new list and the skipped county ZIPs")
    @ApiResponse(responseCode = "400", description = "A ZIP that is not five digits or not a Census ZIP area, a typed "
        + "ZIP or a county in a state where I hold no valid license, an unknown county, or more than 50 ZIPs; the "
        + "message names every invalid entry and why")
    @ApiResponse(responseCode = "409", description = "I hold no VERIFIED, unexpired realtor license")
    public RealtorServiceZipsDTO replace(@Valid @RequestBody RealtorServiceZipsRequest request) {
        return serviceZips.replaceMine(request);
    }
}
