package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.CountyCrimeScoreDTO;
import com.geointelli.ai.property.service.dto.PropertyCrimeContextDTO;
import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.entity.CountyCrimeScore;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;
import com.geointelli.ai.property.service.repository.CountyCrimeScoreRepository;
import com.geointelli.ai.property.service.repository.CountyRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.repository.StateRepository;
import com.geointelli.ai.property.service.service.CountyCrimeScoreService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reads the stored scores of the current method version; a county without a row is NO_DATA. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CountyCrimeScoreServiceImpl implements CountyCrimeScoreService {

    /** Method version served by the endpoints: each county's percentile rank of FDLE's index crime rate (V55). */
    static final String METHOD_VERSION = "fdle-rate-percentile-v1";

    private final CountyCrimeScoreRepository scores;
    private final CountyRepository counties;
    private final StateRepository states;
    private final PropertyRepository properties;

    @Override
    public List<CountyCrimeScoreDTO> getStateScores(Long stateId) {
        requirePositive(stateId, "stateId");
        if (!states.existsById(stateId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "State not found");
        }
        // One query for the counties and one for the scores, whatever the number of counties
        Map<Long, CountyCrimeScore> byCounty = scores.findByCounty_State_IdAndMethodVersion(stateId, METHOD_VERSION)
                .stream().collect(Collectors.toMap(row -> row.getCounty().getId(), Function.identity()));
        return counties.findByState_IdOrderByNameAsc(stateId).stream()
                .map(county -> toDTO(county, byCounty.get(county.getId())))
                .toList();
    }

    @Override
    public CountyCrimeScoreDTO getCountyScore(Long countyId) {
        requirePositive(countyId, "countyId");
        County county = counties.findById(countyId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "County not found"));
        return score(county);
    }

    @Override
    public PropertyCrimeContextDTO getPropertyCrime(Long propertyId) {
        requirePositive(propertyId, "id");
        if (!properties.existsById(propertyId)) {
            throw new PropertyNotFoundException("No property found with id: " + propertyId);
        }
        return counties.findByPropertyId(propertyId)
                .map(county -> PropertyCrimeContextDTO.of(propertyId, score(county)))
                .orElseGet(() -> PropertyCrimeContextDTO.noCounty(propertyId));
    }

    private CountyCrimeScoreDTO score(County county) {
        return toDTO(county, scores.findByCounty_IdAndMethodVersion(county.getId(), METHOD_VERSION).orElse(null));
    }

    private static CountyCrimeScoreDTO toDTO(County county, CountyCrimeScore row) {
        return row == null ? CountyCrimeScoreDTO.noData(county) : CountyCrimeScoreDTO.available(county, row);
    }

    private static void requirePositive(Long id, String name) {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException(name + " must be a positive number");
        }
    }
}
