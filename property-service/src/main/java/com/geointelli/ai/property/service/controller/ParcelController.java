package com.geointelli.ai.property.service.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.geointelli.ai.property.service.dto.ParcelDTO;
import com.geointelli.ai.property.service.service.ParcelService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.AllArgsConstructor;

@RestController
@RequestMapping("/api/parcels")
@AllArgsConstructor
public class ParcelController {
    private final ParcelService parcelService;

    /**
     * Parcels in the visible map area.
     *
     * @param bbox {@code minLon,minLat,maxLon,maxLat}
     * @param state optional state filter (SCRUM-208): two-letter code such as {@code FL}, any case
     * @return up to 500 parcels; with {@code state}, only that state's parcels; 400 when the state is unknown
     */
    @GetMapping
    public ResponseEntity<List<ParcelDTO>> getParcels(@RequestParam String bbox,
                                                      @RequestParam(required = false) String state) {

        String[] coords = bbox.split(",");

        double xmin = Double.parseDouble(coords[0]);
        double ymin = Double.parseDouble(coords[1]);
        double xmax = Double.parseDouble(coords[2]);
        double ymax = Double.parseDouble(coords[3]);

        List<ParcelDTO> parcels = parcelService.getParcelsWithinBoundingBox(xmin, ymin, xmax, ymax, state);

        return ResponseEntity.ok(parcels);
    }

    @GetMapping("/byfolio")
    @Operation(summary = "Read the parcels of a parcel number (folio)", description = "A folio is unique per county, "
        + "except where the county assesses property by town (Connecticut: the county is the planning region and "
        + "two towns may use the same folio). There, give subdivisionId (the town). Without it, the parcels are "
        + "returned when they all belong to one town, otherwise 409 lists the towns to choose from: parcels of "
        + "different towns are never mixed. Counties without towns (Florida, Arizona) need no subdivisionId.")
    @ApiResponse(responseCode = "200", description = "The parcels; empty when none matches")
    @ApiResponse(responseCode = "400", description = "folio or countyId missing, or subdivisionId not a positive "
        + "number")
    @ApiResponse(responseCode = "409", description = "No subdivisionId, and the folio exists in several towns of "
        + "the county; the message lists them with their subdivisionId")
    ResponseEntity<List<ParcelDTO>> getByFolio(
            @RequestParam String folio,
            @RequestParam Long countyId,
            @Parameter(description = "Town (county_subdivisions.id) where the county has towns (Connecticut); "
                + "optional") @RequestParam(required = false) Long subdivisionId) {
        return ResponseEntity.ok(parcelService.getByFolio(folio, countyId, subdivisionId));
    }
}
