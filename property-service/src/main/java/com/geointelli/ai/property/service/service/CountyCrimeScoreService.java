package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.CountyCrimeScoreDTO;
import com.geointelli.ai.property.service.dto.PropertyCrimeContextDTO;

import java.util.List;

/**
 * Stored county crime scores (SCRUM-207). A score covers the whole county and is never the risk of one address; missing
 * data is NO_DATA, never 0 or a low score. Nothing is calculated or saved.
 */
public interface CountyCrimeScoreService {

    /**
     * Lists every county of a state, sorted by name, with its score or NO_DATA.
     *
     * @param stateId id of the state
     * @return one entry per county; empty when the state has no county
     * @throws IllegalArgumentException if stateId is not positive
     * @throws org.springframework.web.server.ResponseStatusException 404 if the state does not exist
     */
    List<CountyCrimeScoreDTO> getStateScores(Long stateId);

    /**
     * Returns the score of one county, or NO_DATA when it has no published figure.
     *
     * @param countyId id of the county
     * @return the score with its source and date
     * @throws IllegalArgumentException if countyId is not positive
     * @throws org.springframework.web.server.ResponseStatusException 404 if the county does not exist
     */
    CountyCrimeScoreDTO getCountyScore(Long countyId);

    /**
     * Returns the score of the property's county, marked as county level. NO_DATA when the property has no county or
     * its county has no published figure.
     *
     * @param propertyId internal ID of the property
     * @return the crime section of the property
     * @throws IllegalArgumentException if propertyId is not positive
     * @throws com.geointelli.ai.property.service.exception.PropertyNotFoundException if the property does not exist
     */
    PropertyCrimeContextDTO getPropertyCrime(Long propertyId);
}
