package com.geointelli.ai.property.service.service.impl;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.dto.CountyLocationDTO;
import com.geointelli.ai.property.service.dto.BoundariesGeoJsonDTO;
import com.geointelli.ai.property.service.dto.StateDTO;
import com.geointelli.ai.property.service.mapper.LocationMapper;
import com.geointelli.ai.property.service.repository.CountyRepository;
import com.geointelli.ai.property.service.repository.StateRepository;
import com.geointelli.ai.property.service.service.LocationService;
import lombok.RequiredArgsConstructor;

/** Reads registered states and counties for the location picker. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LocationServiceImpl implements LocationService {
    private final StateRepository states;
    private final CountyRepository counties;
    private final LocationMapper mapper;

    /** Last boundaries read and when; volatile so every request thread sees the newest copy. */
    private volatile CachedBoundaries boundaries;

    /** {@inheritDoc} Ordered by state name. */
    @Override
    public List<StateDTO> getStates() {
        return states.findAll(Sort.by("name")).stream().map(mapper::toDTO).toList();
    }

    /**
     * {@inheritDoc}
     *
     * @throws ResponseStatusException 404 when no state has the given id
     */
    @Override
    public List<CountyLocationDTO> getCounties(Long stateId) {
        if (!states.existsById(stateId)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "State not found");
        return counties.findByState_IdOrderByNameAsc(stateId).stream().map(mapper::toDTO).toList();
    }

    /**
     * {@inheritDoc} The FeatureCollection is built by PostGIS in one query; the copy in memory is replaced once it
     * is older than {@link #BOUNDARIES_CACHE}. The ETag is the SHA-256 of the text, so it changes exactly when the
     * text changes.
     */
    @Override
    public BoundariesGeoJsonDTO getStateBoundaries() {
        CachedBoundaries cached = boundaries;
        if (cached != null && cached.readAt().plus(BOUNDARIES_CACHE).isAfter(Instant.now())) {
            return cached.value();
        }
        synchronized (this) {
            // another request may have refreshed the copy while this one waited
            cached = boundaries;
            if (cached != null && cached.readAt().plus(BOUNDARIES_CACHE).isAfter(Instant.now())) {
                return cached.value();
            }
            String geoJson = states.findBoundariesGeoJson(BOUNDARIES_TOLERANCE_DEGREES);
            BoundariesGeoJsonDTO value = new BoundariesGeoJsonDTO(geoJson, etag(geoJson));
            boundaries = new CachedBoundaries(value, Instant.now());
            return value;
        }
    }

    /** {@inheritDoc} The ETag is computed the same way as for the state boundaries. */
    @Override
    public BoundariesGeoJsonDTO getCountyBoundaries(String state) {
        StateDTO resolved = requireState(state);
        String geoJson = counties.findBoundariesGeoJson(resolved.getId(), COUNTY_BOUNDARIES_TOLERANCE_DEGREES);
        return new BoundariesGeoJsonDTO(geoJson, etag(geoJson));
    }

    /** {@inheritDoc} The code is tried first, then the name, both without case. */
    @Override
    public StateDTO requireState(String state) {
        if (state == null || state.isBlank()) throw new IllegalArgumentException("state must not be blank");
        String value = state.trim();
        return states.findByCodeIgnoreCase(value)
                .or(() -> states.findByNameIgnoreCase(value))
                .map(mapper::toDTO)
                .orElseThrow(() -> new IllegalArgumentException("Unknown state: " + value));
    }

    private record CachedBoundaries(BoundariesGeoJsonDTO value, Instant readAt) {
    }

    private static String etag(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return "\"" + HexFormat.of().formatHex(hash, 0, 16) + "\"";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
