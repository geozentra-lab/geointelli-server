package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.geointelli.ai.property.service.dto.BoundariesGeoJsonDTO;
import com.geointelli.ai.property.service.entity.State;
import com.geointelli.ai.property.service.mapper.LocationMapperImpl;
import com.geointelli.ai.property.service.repository.CountyRepository;
import com.geointelli.ai.property.service.repository.StateRepository;
import com.geointelli.ai.property.service.service.LocationService;

class LocationServiceImplTest {

    private static final String FL_COUNTIES = "{\"type\":\"FeatureCollection\",\"features\":[{\"id\":1}]}";
    private static final String TX_COUNTIES = "{\"type\":\"FeatureCollection\",\"features\":[{\"id\":2}]}";

    private final StateRepository states = mock(StateRepository.class);
    private final CountyRepository counties = mock(CountyRepository.class);
    private final LocationServiceImpl service = new LocationServiceImpl(states, counties, new LocationMapperImpl());

    private static State state(long id, String code, String name) {
        State state = new State();
        state.setId(id);
        state.setCode(code);
        state.setName(name);
        return state;
    }

    @BeforeEach
    void knownStates() {
        when(states.findByCodeIgnoreCase(anyString())).thenReturn(Optional.empty());
        when(states.findByNameIgnoreCase(anyString())).thenReturn(Optional.empty());
        when(states.findByCodeIgnoreCase("fl")).thenReturn(Optional.of(state(12, "FL", "Florida")));
        when(states.findByCodeIgnoreCase("FL")).thenReturn(Optional.of(state(12, "FL", "Florida")));
        when(states.findByNameIgnoreCase("florida")).thenReturn(Optional.of(state(12, "FL", "Florida")));
        when(states.findByCodeIgnoreCase("TX")).thenReturn(Optional.of(state(48, "TX", "Texas")));
    }

    @Nested
    @DisplayName("requireState")
    class RequireState {

        @Test
        @DisplayName("Finds a state by code or by name, trimmed")
        void byCodeOrName() {
            assertEquals(12L, service.requireState(" fl ").getId());
            assertEquals("FL", service.requireState("florida").getCode());
            assertEquals("Florida", service.requireState("FL").getName());
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "  "})
        @DisplayName("A blank state is refused")
        void blank(String state) {
            assertEquals("state must not be blank",
                    assertThrows(IllegalArgumentException.class, () -> service.requireState(state)).getMessage());
        }

        @Test
        @DisplayName("A missing or unknown state is refused with its name")
        void unknown() {
            assertEquals("state must not be blank",
                    assertThrows(IllegalArgumentException.class, () -> service.requireState(null)).getMessage());
            assertEquals("Unknown state: Atlantis",
                    assertThrows(IllegalArgumentException.class, () -> service.requireState(" Atlantis ")).getMessage());
        }
    }

    @Nested
    @DisplayName("Boundaries")
    class Boundaries {

        @Test
        @DisplayName("County boundaries are read once per state and kept, so a current ETag costs no query")
        void countyBoundariesCachedPerState() {
            when(counties.findBoundariesGeoJson(12L, LocationService.COUNTY_BOUNDARIES_TOLERANCE_DEGREES))
                    .thenReturn(FL_COUNTIES);
            when(counties.findBoundariesGeoJson(48L, LocationService.COUNTY_BOUNDARIES_TOLERANCE_DEGREES))
                    .thenReturn(TX_COUNTIES);

            BoundariesGeoJsonDTO florida = service.getCountyBoundaries("FL");
            BoundariesGeoJsonDTO floridaAgain = service.getCountyBoundaries("florida");
            BoundariesGeoJsonDTO texas = service.getCountyBoundaries("TX");

            assertEquals(FL_COUNTIES, florida.geoJson());
            assertSame(florida, floridaAgain);
            assertEquals(TX_COUNTIES, texas.geoJson());
            assertNotEquals(florida.etag(), texas.etag());
            verify(counties, times(1)).findBoundariesGeoJson(12L, LocationService.COUNTY_BOUNDARIES_TOLERANCE_DEGREES);
            verify(counties, times(1)).findBoundariesGeoJson(48L, LocationService.COUNTY_BOUNDARIES_TOLERANCE_DEGREES);
        }

        @Test
        @DisplayName("An unknown state is refused before any boundary is read")
        void countyBoundariesUnknownState() {
            assertThrows(IllegalArgumentException.class, () -> service.getCountyBoundaries("ZZ"));
            verify(counties, never()).findBoundariesGeoJson(anyLong(), anyDouble());
        }

        @Test
        @DisplayName("State boundaries are read once and kept; the ETag is a quoted SHA-256 prefix of the text")
        void stateBoundariesCached() {
            when(states.findBoundariesGeoJson(LocationService.BOUNDARIES_TOLERANCE_DEGREES)).thenReturn(FL_COUNTIES);

            BoundariesGeoJsonDTO first = service.getStateBoundaries();
            BoundariesGeoJsonDTO second = service.getStateBoundaries();

            assertSame(first, second);
            verify(states, times(1)).findBoundariesGeoJson(LocationService.BOUNDARIES_TOLERANCE_DEGREES);
            assertTrue(first.etag().matches("\"[0-9a-f]{32}\""), first.etag());
            // same text, same ETag: the county answer of Florida has the same text here
            when(counties.findBoundariesGeoJson(12L, LocationService.COUNTY_BOUNDARIES_TOLERANCE_DEGREES))
                    .thenReturn(FL_COUNTIES);
            assertEquals(first.etag(), service.getCountyBoundaries("FL").etag());
        }
    }
}
