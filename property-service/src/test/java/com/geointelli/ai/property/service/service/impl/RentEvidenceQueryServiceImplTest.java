package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import com.geointelli.ai.property.service.dto.RentEvidenceObservationDTO;
import com.geointelli.ai.property.service.dto.RentEvidenceResponseDTO;
import com.geointelli.ai.property.service.dto.RentEvidenceResponseDTO.Coverage;
import com.geointelli.ai.property.service.entity.RentEvidenceObservation;
import com.geointelli.ai.property.service.entity.RentEvidenceType;
import com.geointelli.ai.property.service.entity.RentGeographyLevel;
import com.geointelli.ai.property.service.entity.RentPeriod;
import com.geointelli.ai.property.service.repository.RentEvidenceObservationRepository;

/** Validation, coverage and the explicit ANNUAL-to-monthly conversion of the rent evidence read (SCRUM-132). */
class RentEvidenceQueryServiceImplTest {

    private RentEvidenceObservationRepository observations;
    private RentEvidenceQueryServiceImpl service;

    @BeforeEach
    void setUp() {
        observations = mock(RentEvidenceObservationRepository.class);
        service = new RentEvidenceQueryServiceImpl(observations);
    }

    private static RentEvidenceObservation row(RentEvidenceType type, RentPeriod period, String median) {
        RentEvidenceObservation row = new RentEvidenceObservation();
        row.setId(1L);
        row.setEvidenceType(type);
        row.setSource("SAMPLE_LEASES");
        row.setGeographyLevel(RentGeographyLevel.COUNTY);
        row.setGeographyCode("12086");
        row.setPeriodStart(LocalDate.of(2025, 1, 1));
        row.setPeriodEnd(LocalDate.of(2025, 12, 31));
        row.setRentPeriod(period);
        row.setMedianRent(new BigDecimal(median));
        row.setMedianRentPerSqft(new BigDecimal("30.0000"));
        return row;
    }

    /** Every read of the geography returns these rows; per-type coverage reads return what {@code byType} says. */
    private void stored(List<RentEvidenceObservation> rows, boolean asking, boolean achieved) {
        when(observations.findGeography(eq(RentGeographyLevel.COUNTY), eq("12086"), isNull(), any(), any(), any(),
            any(), any())).thenReturn(page(rows));
        when(observations.findGeography(eq(RentGeographyLevel.COUNTY), eq("12086"), eq(RentEvidenceType.ASKING), any(),
            any(), any(), any(), any())).thenReturn(page(asking ? rows : List.of()));
        when(observations.findGeography(eq(RentGeographyLevel.COUNTY), eq("12086"), eq(RentEvidenceType.ACHIEVED),
            any(), any(), any(), any(), any())).thenReturn(page(achieved ? rows : List.of()));
    }

    private static Page<RentEvidenceObservation> page(List<RentEvidenceObservation> rows) {
        return new PageImpl<>(rows, PageRequest.of(0, 50), rows.size());
    }

    @Test
    @DisplayName("When both rent types have rows, then coverage is AVAILABLE without a note")
    void whenBothTypes_thenAvailable() {
        stored(List.of(row(RentEvidenceType.ACHIEVED, RentPeriod.MONTHLY, "2500")), true, true);

        RentEvidenceResponseDTO result = service.find(RentGeographyLevel.COUNTY, " 12086 ", null, null, null, null,
            null, false, 0, 50);

        assertEquals(Coverage.AVAILABLE, result.coverage());
        assertEquals(List.of(RentEvidenceType.ASKING, RentEvidenceType.ACHIEVED), result.availableTypes());
        assertEquals(List.of(), result.missingTypes());
        assertNull(result.note());
        assertEquals("12086", result.geographyCode());
        assertEquals(1, result.observations().content().size());
    }

    @Test
    @DisplayName("When only achieved rents exist, then coverage is PARTIAL and the note names asking")
    void whenOneTypeMissing_thenPartial() {
        stored(List.of(row(RentEvidenceType.ACHIEVED, RentPeriod.MONTHLY, "2500")), false, true);

        RentEvidenceResponseDTO result = service.find(RentGeographyLevel.COUNTY, "12086", null, null, null, null,
            null, false, 0, 50);

        assertEquals(Coverage.PARTIAL, result.coverage());
        assertEquals(List.of(RentEvidenceType.ASKING), result.missingTypes());
        assertEquals("No asking rent evidence for COUNTY 12086 under these filters.", result.note());
    }

    @Test
    @DisplayName("When nothing is imported, then NO_COVERAGE and an empty page")
    void whenNothing_thenNoCoverage() {
        stored(List.of(), false, false);

        RentEvidenceResponseDTO result = service.find(RentGeographyLevel.COUNTY, "12086", null, null, null, null,
            null, false, 0, 50);

        assertEquals(Coverage.NO_COVERAGE, result.coverage());
        assertEquals(List.of(), result.observations().content());
        assertEquals("No asking or achieved rent evidence for COUNTY 12086 under these filters.", result.note());
    }

    @Test
    @DisplayName("When asMonthly is asked, then ANNUAL rows are divided by 12 and marked; MONTHLY rows stay as they are")
    void whenAsMonthly_thenAnnualConverted() {
        stored(List.of(row(RentEvidenceType.ACHIEVED, RentPeriod.ANNUAL, "30000"),
            row(RentEvidenceType.ACHIEVED, RentPeriod.MONTHLY, "2500")), true, true);

        List<RentEvidenceObservationDTO> rows = service.find(RentGeographyLevel.COUNTY, "12086", null, null, null,
            null, null, true, 0, 50).observations().content();

        assertEquals(RentPeriod.MONTHLY, rows.get(0).rentPeriod());
        assertEquals(RentPeriod.ANNUAL, rows.get(0).convertedFrom());
        assertEquals(new BigDecimal("2500.00"), rows.get(0).medianRent());
        assertEquals(new BigDecimal("2.5000"), rows.get(0).medianRentPerSqft());
        assertEquals(RentPeriod.MONTHLY, rows.get(1).rentPeriod());
        assertNull(rows.get(1).convertedFrom());
        assertEquals(new BigDecimal("2500"), rows.get(1).medianRent());
    }

    @Test
    @DisplayName("When asMonthly is not asked, then ANNUAL rows are returned per year as published")
    void whenNotAsMonthly_thenAsPublished() {
        stored(List.of(row(RentEvidenceType.ACHIEVED, RentPeriod.ANNUAL, "30000")), true, true);

        RentEvidenceObservationDTO row = service.find(RentGeographyLevel.COUNTY, "12086", null, null, null, null,
            null, false, 0, 50).observations().content().get(0);

        assertEquals(RentPeriod.ANNUAL, row.rentPeriod());
        assertNull(row.convertedFrom());
        assertEquals(new BigDecimal("30000"), row.medianRent());
    }

    @Test
    @DisplayName("When a state code and a source are given in lower case, then they are read upper-cased")
    void whenLowerCase_thenNormalised() {
        when(observations.findGeography(any(), any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(page(List.of()));

        RentEvidenceResponseDTO result = service.find(RentGeographyLevel.STATE, "fl", RentEvidenceType.ASKING,
            "sample_listings", RentPeriod.MONTHLY, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), false, 2, 10);

        assertEquals("FL", result.geographyCode());
        verify(observations).findGeography(RentGeographyLevel.STATE, "FL", RentEvidenceType.ASKING, "SAMPLE_LISTINGS",
            RentPeriod.MONTHLY, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), PageRequest.of(2, 10));
        assertEquals(List.of(RentEvidenceType.ASKING), result.missingTypes(), "only the requested type is checked");
    }

    @Test
    @DisplayName("When the geography, the window or the paging is invalid, then 400 before any read")
    void whenInvalid_thenRefused() {
        assertThrows(IllegalArgumentException.class,
            () -> service.find(null, "12086", null, null, null, null, null, false, 0, 50));
        assertThrows(IllegalArgumentException.class,
            () -> service.find(RentGeographyLevel.COUNTY, " ", null, null, null, null, null, false, 0, 50));
        assertThrows(IllegalArgumentException.class,
            () -> service.find(RentGeographyLevel.STATE, "FLA", null, null, null, null, null, false, 0, 50));
        assertThrows(IllegalArgumentException.class,
            () -> service.find(RentGeographyLevel.TRACT, "12086", null, null, null, null, null, false, 0, 50));
        assertThrows(IllegalArgumentException.class, () -> service.find(RentGeographyLevel.COUNTY, "12086", null,
            null, null, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 1), false, 0, 50));
        assertThrows(IllegalArgumentException.class,
            () -> service.find(RentGeographyLevel.COUNTY, "12086", null, null, null, null, null, false, -1, 50));
        assertThrows(IllegalArgumentException.class,
            () -> service.find(RentGeographyLevel.COUNTY, "12086", null, null, null, null, null, false, 0, 0));
        assertThrows(IllegalArgumentException.class,
            () -> service.find(RentGeographyLevel.COUNTY, "12086", null, null, null, null, null, false, 0, 201));
        verifyNoInteractions(observations);
    }
}
