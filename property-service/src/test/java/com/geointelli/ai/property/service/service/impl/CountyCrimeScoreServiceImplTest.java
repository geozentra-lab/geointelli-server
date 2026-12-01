package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.dto.CountyCrimeScoreDTO;
import com.geointelli.ai.property.service.dto.PropertyCrimeContextDTO;
import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.entity.CountyCrimeScore;
import com.geointelli.ai.property.service.entity.State;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;
import com.geointelli.ai.property.service.repository.CountyCrimeScoreRepository;
import com.geointelli.ai.property.service.repository.CountyRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.repository.StateRepository;

/** County crime scores (SCRUM-207): stored values unchanged, missing data NO_DATA, never 0 or low. */
class CountyCrimeScoreServiceImplTest {
    private static final String METHOD = CountyCrimeScoreServiceImpl.METHOD_VERSION;

    private final CountyCrimeScoreRepository scores = mock(CountyCrimeScoreRepository.class);
    private final CountyRepository counties = mock(CountyRepository.class);
    private final StateRepository states = mock(StateRepository.class);
    private final PropertyRepository properties = mock(PropertyRepository.class);
    private final CountyCrimeScoreServiceImpl service =
            new CountyCrimeScoreServiceImpl(scores, counties, states, properties);

    private final County miamiDade = county(10L, "Miami-Dade");
    private final County liberty = county(11L, "Liberty");

    private static County county(Long id, String name) {
        State state = new State();
        state.setId(1L);
        state.setCode("FL");
        County county = new County();
        county.setId(id);
        county.setName(name);
        county.setState(state);
        return county;
    }

    private static CountyCrimeScore row(County county) {
        CountyCrimeScore row = new CountyCrimeScore();
        row.setCounty(county);
        row.setMethodVersion(METHOD);
        row.setScore(new BigDecimal("89.55"));
        row.setSourceValue(new BigDecimal("2859.58"));
        row.setSourceScale("Index crimes per 100,000 residents");
        row.setSourceName("FDLE");
        row.setSourceUrl("https://example.org/crime");
        row.setDataYear(2020);
        row.setCollectedOn(LocalDate.of(2026, 11, 30));
        return row;
    }

    private static void assertNoData(CountyCrimeScoreDTO dto) {
        assertThat(dto.status()).isEqualTo("NO_DATA");
        assertThat(dto.geographyLevel()).isEqualTo("COUNTY");
        assertThat(dto.score()).isNull();
        assertThat(dto.ratingLabel()).isNull();
        assertThat(dto.sourceName()).isNull();
        assertThat(dto.note()).isEqualTo(CountyCrimeScoreDTO.NOTE_NO_DATA);
    }

    @Test
    @DisplayName("When the county has a row, then its stored values are returned as a county-level figure")
    void whenCountyHasRow_thenAvailable() {
        when(counties.findById(10L)).thenReturn(Optional.of(miamiDade));
        when(scores.findByCounty_IdAndMethodVersion(10L, METHOD)).thenReturn(Optional.of(row(miamiDade)));

        assertThat(service.getCountyScore(10L)).isEqualTo(new CountyCrimeScoreDTO(10L, "Miami-Dade", "FL", "COUNTY",
                "AVAILABLE", new BigDecimal("89.55"), null, new BigDecimal("2859.58"),
                "Index crimes per 100,000 residents", "FDLE", "https://example.org/crime", 2020,
                LocalDate.of(2026, 11, 30), "fdle-rate-percentile-v1", CountyCrimeScoreDTO.NOTE_COUNTY_LEVEL));
    }

    @Test
    @DisplayName("When the county has no row, then NO_DATA with null values")
    void whenCountyHasNoRow_thenNoData() {
        when(counties.findById(11L)).thenReturn(Optional.of(liberty));
        when(scores.findByCounty_IdAndMethodVersion(11L, METHOD)).thenReturn(Optional.empty());

        assertNoData(service.getCountyScore(11L));
    }

    @Test
    @DisplayName("When the county does not exist, then 404")
    void whenCountyUnknown_thenNotFound() {
        when(counties.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getCountyScore(99L)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    @DisplayName("When listing a state, then every county is there, NO_DATA for one without a row")
    void whenListingState_thenEveryCounty() {
        when(states.existsById(1L)).thenReturn(true);
        when(counties.findByState_IdOrderByNameAsc(1L)).thenReturn(List.of(liberty, miamiDade));
        when(scores.findByCounty_State_IdAndMethodVersion(1L, METHOD)).thenReturn(List.of(row(miamiDade)));

        List<CountyCrimeScoreDTO> list = service.getStateScores(1L);

        assertThat(list).extracting(CountyCrimeScoreDTO::countyName).containsExactly("Liberty", "Miami-Dade");
        assertNoData(list.get(0));
        assertThat(list.get(1).score()).isEqualByComparingTo("89.55");
    }

    @Test
    @DisplayName("When the state does not exist, then 404")
    void whenStateUnknown_thenNotFound() {
        assertThatThrownBy(() -> service.getStateScores(99L)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    @DisplayName("When the property's county has a row, then the crime section holds it, marked as county level")
    void whenPropertyCountyHasRow_thenAvailable() {
        when(properties.existsById(100L)).thenReturn(true);
        when(counties.findByPropertyId(100L)).thenReturn(Optional.of(miamiDade));
        when(scores.findByCounty_IdAndMethodVersion(10L, METHOD)).thenReturn(Optional.of(row(miamiDade)));

        PropertyCrimeContextDTO crime = service.getPropertyCrime(100L);

        assertThat(crime.propertyId()).isEqualTo(100L);
        assertThat(crime.status()).isEqualTo("AVAILABLE");
        assertThat(crime.geographyLevel()).isEqualTo("COUNTY");
        assertThat(crime.county().score()).isEqualByComparingTo("89.55");
        assertThat(crime.county().sourceName()).isEqualTo("FDLE");
        assertThat(crime.county().dataYear()).isEqualTo(2020);
        assertThat(crime.note()).isEqualTo(CountyCrimeScoreDTO.NOTE_COUNTY_LEVEL);
    }

    @Test
    @DisplayName("When the property's county has no row, then NO_DATA for that county")
    void whenPropertyCountyHasNoRow_thenNoData() {
        when(properties.existsById(101L)).thenReturn(true);
        when(counties.findByPropertyId(101L)).thenReturn(Optional.of(liberty));
        when(scores.findByCounty_IdAndMethodVersion(11L, METHOD)).thenReturn(Optional.empty());

        PropertyCrimeContextDTO crime = service.getPropertyCrime(101L);

        assertThat(crime.status()).isEqualTo("NO_DATA");
        assertThat(crime.county().countyName()).isEqualTo("Liberty");
        assertNoData(crime.county());
    }

    @Test
    @DisplayName("When the property has no county, then NO_DATA without a county")
    void whenPropertyHasNoCounty_thenNoData() {
        when(properties.existsById(102L)).thenReturn(true);
        when(counties.findByPropertyId(102L)).thenReturn(Optional.empty());

        PropertyCrimeContextDTO crime = service.getPropertyCrime(102L);

        assertThat(crime.status()).isEqualTo("NO_DATA");
        assertThat(crime.county()).isNull();
        assertThat(crime.note()).isEqualTo(PropertyCrimeContextDTO.NOTE_NO_COUNTY);
    }

    @Test
    @DisplayName("When the property does not exist, then not found")
    void whenPropertyUnknown_thenNotFound() {
        assertThatThrownBy(() -> service.getPropertyCrime(999L)).isInstanceOf(PropertyNotFoundException.class);
    }

    @Test
    @DisplayName("When an id is null or not positive, then rejected before any read")
    void whenIdInvalid_thenRejected() {
        for (Long id : new Long[]{null, 0L, -1L}) {
            assertThatThrownBy(() -> service.getStateScores(id)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.getCountyScore(id)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.getPropertyCrime(id)).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(scores, counties, states, properties);
    }
}
