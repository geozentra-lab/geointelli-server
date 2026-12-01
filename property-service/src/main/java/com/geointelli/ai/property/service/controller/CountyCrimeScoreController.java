package com.geointelli.ai.property.service.controller;

import com.geointelli.ai.property.service.dto.CountyCrimeScoreDTO;
import com.geointelli.ai.property.service.dto.PropertyCrimeContextDTO;
import com.geointelli.ai.property.service.service.CountyCrimeScoreService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Stored county crime scores (SCRUM-207), by state, by county and for the county of a property. Any signed-in user;
 * the scores are public figures owned by no user.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Tag(name = "Crime scores", description = "County-level crime scores with their source and date.")
public class CountyCrimeScoreController {

    private final CountyCrimeScoreService crimeScores;

    @GetMapping("/locations/counties/crime-scores")
    @Operation(summary = "Crime scores of the counties of a state", description = "Every county of the state, sorted "
            + "by name, with its county-level score (0 to 100, higher means more reported crime), label, source, URL "
            + "and date. A county without a published figure is NO_DATA with null values, never 0 or low. "
            + "400 if stateId is missing or invalid; 404 if the state does not exist.")
    public List<CountyCrimeScoreDTO> getStateScores(@RequestParam Long stateId) {
        return crimeScores.getStateScores(stateId);
    }

    @GetMapping("/locations/counties/{countyId}/crime-score")
    @Operation(summary = "Crime score of a county", description = "County-level score with its source and date; "
            + "NO_DATA when the county has no published figure. 400 if countyId is invalid; 404 if the county does "
            + "not exist.")
    public CountyCrimeScoreDTO getCountyScore(@PathVariable Long countyId) {
        return crimeScores.getCountyScore(countyId);
    }

    @GetMapping("/properties/id/{id}/location-intelligence/crime")
    @Operation(summary = "Crime context of a property", description = "Score of the property's county, marked as "
            + "county level: it is not the risk of the address. NO_DATA when the property has no county or its county "
            + "has no published figure. 400 if the ID is invalid; 404 if the property does not exist.")
    public PropertyCrimeContextDTO getPropertyCrime(@PathVariable Long id) {
        return crimeScores.getPropertyCrime(id);
    }
}
