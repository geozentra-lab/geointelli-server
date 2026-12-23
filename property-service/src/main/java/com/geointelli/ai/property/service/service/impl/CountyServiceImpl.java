package com.geointelli.ai.property.service.service.impl;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.repository.CountyRepository;
import com.geointelli.ai.property.service.service.CountyService;
import com.geointelli.ai.property.service.util.UsStates;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CountyServiceImpl implements CountyService {
    private final CountyRepository countyRepository;

    @Override
    @Transactional
    public void ensureExists(String county, String state) {
        if (county == null || county.isBlank() || state == null || state.isBlank()) {
            throw new IllegalArgumentException("County and state are required");
        }
        String countyName = county.trim();
        String stateInput = state.trim();
        if (countyName.length() > 100) {
            throw new IllegalArgumentException("County name must not exceed 100 characters");
        }
        if (countyRepository.findByCountyAndState(countyName, stateInput).isPresent()) {
            return;
        }
        UsStates.UsState entry = UsStates.byCodeOrName(stateInput)
            .orElseThrow(() -> new IllegalArgumentException("Unknown U.S. state: " + state));
        countyRepository.insertStateIfAbsent(entry.code(), entry.name());
        countyRepository.insertCountyIfAbsent(countyName, entry.code());
        resolve(countyName, stateInput);
    }

    @Override
    public County resolve(String county, String state) {
        if (county == null || county.isBlank() || state == null || state.isBlank()) {
            throw new IllegalArgumentException("County and state are required");
        }
        return countyRepository.findByCountyAndState(county.trim(), state.trim())
            .orElseThrow(() -> new IllegalArgumentException(
                "Configure county '" + county + "' in state '" + state + "' before importing properties"));
    }

    @Override
    public County miamiDade() {
        return resolve("Miami-Dade", "FL");
    }
}
