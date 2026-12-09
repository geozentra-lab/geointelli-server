package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.entity.RentEvidenceObservation;
import com.geointelli.ai.property.service.entity.RentEvidenceType;
import com.geointelli.ai.property.service.entity.RentGeographyLevel;
import com.geointelli.ai.property.service.entity.RentObservationKind;
import com.geointelli.ai.property.service.entity.RentPeriod;
import com.geointelli.ai.property.service.entity.State;
import com.geointelli.ai.property.service.repository.CountyRepository;
import com.geointelli.ai.property.service.repository.RentEvidenceObservationRepository;
import com.geointelli.ai.property.service.repository.StateRepository;

/** Row rules of the rent evidence import (SCRUM-132), with the repositories mocked. */
class RentEvidenceImportServiceImplTest {

    private RentEvidenceObservationRepository observations;
    private StateRepository states;
    private CountyRepository counties;
    private Consumer<CSVRecord> importer;
    private UUID jobId;
    private State florida;
    private State georgia;
    private County miamiDade;

    @BeforeEach
    void setUp() {
        observations = mock(RentEvidenceObservationRepository.class);
        states = mock(StateRepository.class);
        counties = mock(CountyRepository.class);
        florida = state(10L, "FL");
        georgia = state(13L, "GA");
        miamiDade = new County();
        miamiDade.setId(1L);
        miamiDade.setName("Miami-Dade");
        miamiDade.setState(florida);
        when(states.findByCodeIgnoreCase("FL")).thenReturn(Optional.of(florida));
        when(states.findByCodeIgnoreCase("GA")).thenReturn(Optional.of(georgia));
        when(counties.findIdByFipsCode("12086")).thenReturn(Optional.of(1L));
        when(counties.findById(1L)).thenReturn(Optional.of(miamiDade));
        when(counties.findByCountyAndState("Miami-Dade", "FL")).thenReturn(Optional.of(miamiDade));
        when(observations.findObservation(any(), any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(Optional.empty());
        jobId = UUID.randomUUID();
        importer = new RentEvidenceImportServiceImpl(observations, states, counties).rowImporter(jobId);
    }

    private static State state(long id, String code) {
        State state = new State();
        state.setId(id);
        state.setCode(code);
        return state;
    }

    /** An ASKING row of Miami-Dade (county FIPS 12086) for October 2026, monthly, all sizes. */
    private static Map<String, String> countyRow() {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("source", "sample_listings");
        row.put("evidence_type", "asking");
        row.put("geography_level", "COUNTY");
        row.put("geography_code", "12086");
        row.put("period_start", "2026-10-01");
        row.put("period_end", "2026-10-31");
        row.put("rent_period", "MONTHLY");
        row.put("median_rent", "2850");
        return row;
    }

    /** Parses one data row with the given columns, as the CSV job worker hands it over. */
    private static CSVRecord record(Map<String, String> row) {
        String header = String.join(",", row.keySet());
        String values = String.join(",", row.values().stream().map(v -> v.contains(",") ? "\"" + v + "\"" : v).toList());
        try {
            return CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build()
                .parse(new StringReader(header + "\n" + values + "\n")).getRecords().get(0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private RentEvidenceObservation imported(Map<String, String> row) {
        importer.accept(record(row));
        ArgumentCaptor<RentEvidenceObservation> saved = ArgumentCaptor.forClass(RentEvidenceObservation.class);
        verify(observations).save(saved.capture());
        return saved.getValue();
    }

    private String refused(Map<String, String> row) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> importer.accept(record(row)));
        verify(observations, never()).save(any());
        return error.getMessage();
    }

    @Test
    @DisplayName("When a county row is valid, then it is stored as published, linked to its county and state")
    void whenCountyRowValid_thenStored() {
        RentEvidenceObservation row = imported(countyRow());

        assertEquals("SAMPLE_LISTINGS", row.getSource());
        assertEquals(RentEvidenceType.ASKING, row.getEvidenceType());
        assertEquals(RentGeographyLevel.COUNTY, row.getGeographyLevel());
        assertEquals("12086", row.getGeographyCode());
        assertEquals(LocalDate.of(2026, 10, 1), row.getPeriodStart());
        assertEquals(LocalDate.of(2026, 10, 31), row.getPeriodEnd());
        assertEquals(RentPeriod.MONTHLY, row.getRentPeriod());
        assertNull(row.getBedrooms(), "no bedrooms means all sizes together");
        assertEquals(0, new BigDecimal("2850").compareTo(row.getMedianRent()));
        assertEquals("USD", row.getCurrency());
        assertEquals(RentObservationKind.ACTUAL, row.getObservationKind());
        assertSame(miamiDade, row.getCounty());
        assertSame(florida, row.getState());
        assertEquals(jobId.toString(), row.getImportJobId());
        assertTrue(row.getImportedAt() != null);
    }

    @Test
    @DisplayName("When the same observation is imported again, then its row is updated instead of a second one")
    void whenObservationExists_thenUpdated() {
        RentEvidenceObservation existing = new RentEvidenceObservation();
        existing.setId(99L);
        when(observations.findObservation("SAMPLE_LISTINGS", RentEvidenceType.ASKING, RentGeographyLevel.COUNTY,
            "12086", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), RentPeriod.MONTHLY, null))
            .thenReturn(Optional.of(existing));
        Map<String, String> row = countyRow();
        row.put("median_rent", "2900");

        RentEvidenceObservation saved = imported(row);

        assertSame(existing, saved);
        assertEquals(99L, saved.getId());
        assertEquals(0, new BigDecimal("2900").compareTo(saved.getMedianRent()));
    }

    @Test
    @DisplayName("When amounts carry a dollar sign and thousands separators, then they are read as numbers")
    void whenAmountsFormatted_thenParsed() {
        Map<String, String> row = countyRow();
        row.put("rent_period", "ANNUAL");
        row.put("median_rent", "$34,200.50");
        row.put("median_rent_moe", "1,250");
        row.put("sample_count", "1,800");
        row.put("bedrooms", "0");

        RentEvidenceObservation saved = imported(row);

        assertEquals(RentPeriod.ANNUAL, saved.getRentPeriod());
        assertEquals(0, new BigDecimal("34200.50").compareTo(saved.getMedianRent()), "stored per year, not converted");
        assertEquals(0, new BigDecimal("1250").compareTo(saved.getMedianRentMoe()));
        assertEquals(1800, saved.getSampleCount());
        assertEquals((short) 0, saved.getBedrooms(), "0 bedrooms is a studio, not all sizes");
    }

    @Test
    @DisplayName("When a STATE row is imported, then its code is upper-cased and the state is linked")
    void whenStateRow_thenStateLinked() {
        Map<String, String> row = countyRow();
        row.put("geography_level", "STATE");
        row.put("geography_code", "fl");

        RentEvidenceObservation saved = imported(row);

        assertEquals("FL", saved.getGeographyCode());
        assertSame(florida, saved.getState());
        assertNull(saved.getCounty());
    }

    @Test
    @DisplayName("When a TRACT row is imported, then its county is found from the first five digits")
    void whenTractRow_thenCountyFromFips() {
        Map<String, String> row = countyRow();
        row.put("geography_level", "TRACT");
        row.put("geography_code", "12086000107");

        RentEvidenceObservation saved = imported(row);

        assertSame(miamiDade, saved.getCounty());
        assertSame(florida, saved.getState());
    }

    @Test
    @DisplayName("When a ZIP row names its state and county, then both are linked by name")
    void whenZipRow_thenCountyByName() {
        Map<String, String> row = countyRow();
        row.put("geography_level", "ZIP");
        row.put("geography_code", "33139");
        row.put("state_code", "fl");
        row.put("county_name", "Miami-Dade");

        RentEvidenceObservation saved = imported(row);

        assertSame(miamiDade, saved.getCounty());
        assertSame(florida, saved.getState());
    }

    @Test
    @DisplayName("When the county FIPS code is not configured, then the row is stored without a county")
    void whenCountyUnknown_thenStoredWithoutCounty() {
        Map<String, String> row = countyRow();
        row.put("geography_code", "12011");
        row.put("state_code", "FL");

        RentEvidenceObservation saved = imported(row);

        assertNull(saved.getCounty());
        assertSame(florida, saved.getState());
    }

    @Test
    @DisplayName("When state_code contradicts the county found by FIPS, then the row is refused")
    void whenStateContradictsCounty_thenRefused() {
        Map<String, String> row = countyRow();
        row.put("state_code", "GA");

        assertTrue(refused(row).contains("does not match county FIPS 12086"));
    }

    @Test
    @DisplayName("When the state is unknown or not two letters, then the row is refused")
    void whenStateInvalid_thenRefused() {
        when(states.findByCodeIgnoreCase("ZZ")).thenReturn(Optional.empty());
        Map<String, String> unknown = countyRow();
        unknown.put("state_code", "ZZ");
        assertEquals("unknown state 'ZZ'", refused(unknown));

        Map<String, String> malformed = countyRow();
        malformed.put("state_code", "Florida");
        assertTrue(refused(malformed).startsWith("state_code: use a two-letter state code"));
    }

    @Test
    @DisplayName("When rows of one job name the same state and county, then each is looked up once")
    void whenSameGeographyTwice_thenLookedUpOnce() {
        Map<String, String> row = countyRow();
        row.put("state_code", "FL");
        importer.accept(record(row));
        row.put("period_start", "2026-11-01");
        row.put("period_end", "2026-11-30");
        importer.accept(record(row));

        verify(observations, times(2)).save(any());
        verify(states, times(1)).findByCodeIgnoreCase("FL");
        verify(counties, times(1)).findIdByFipsCode("12086");
    }

    @Test
    @DisplayName("When a required column is empty or an enum value is unknown, then the row is refused naming it")
    void whenRequiredMissing_thenRefused() {
        Map<String, String> noSource = countyRow();
        noSource.put("source", " ");
        assertEquals("source is required", refused(noSource));

        Map<String, String> badType = countyRow();
        badType.put("evidence_type", "OFFERED");
        assertTrue(refused(badType).startsWith("evidence_type: expected one of [ASKING, ACHIEVED]"));

        Map<String, String> noPeriod = countyRow();
        noPeriod.remove("rent_period");
        assertEquals("rent_period is required", refused(noPeriod));
    }

    @Test
    @DisplayName("When the geography code does not fit its level, then the row is refused")
    void whenCodeDoesNotFitLevel_thenRefused() {
        Map<String, String> shortTract = countyRow();
        shortTract.put("geography_level", "TRACT");
        assertEquals("geography_code: a TRACT row needs a 11-digit code, got '12086'", refused(shortTract));

        Map<String, String> letters = countyRow();
        letters.put("geography_code", "12A86");
        assertTrue(refused(letters).startsWith("geography_code: a COUNTY row needs a 5-digit code"));
    }

    @Test
    @DisplayName("When the dates are malformed or the period ends before it starts, then the row is refused")
    void whenPeriodInvalid_thenRefused() {
        Map<String, String> malformed = countyRow();
        malformed.put("period_start", "10/01/2026");
        assertTrue(refused(malformed).startsWith("period_start: expected a date like 2026-01-31"));

        Map<String, String> inverted = countyRow();
        inverted.put("period_end", "2026-09-30");
        assertEquals("period_end must not be before period_start", refused(inverted));
    }

    @Test
    @DisplayName("When a row has no rent figure, or a margin of error without its median, then it is refused")
    void whenFiguresInvalid_thenRefused() {
        Map<String, String> noAmount = countyRow();
        noAmount.remove("median_rent");
        noAmount.put("sample_count", "12");
        assertTrue(refused(noAmount).startsWith("a row needs at least one of median_rent"));

        Map<String, String> moeAlone = countyRow();
        moeAlone.remove("median_rent");
        moeAlone.put("average_rent", "3000");
        moeAlone.put("median_rent_moe", "100");
        assertEquals("median_rent_moe needs a median_rent on the same row", refused(moeAlone));
    }

    @Test
    @DisplayName("When a number is negative, not a number, or bedrooms is above 20, then the row is refused")
    void whenNumbersInvalid_thenRefused() {
        Map<String, String> negative = countyRow();
        negative.put("median_rent", "-1");
        assertEquals("median_rent must not be negative", refused(negative));

        Map<String, String> text = countyRow();
        text.put("average_rent", "n/a");
        assertTrue(refused(text).startsWith("average_rent: expected a number"));

        Map<String, String> bedrooms = countyRow();
        bedrooms.put("bedrooms", "25");
        assertEquals("bedrooms must be between 0 and 20, got 25", refused(bedrooms));
    }

    @Test
    @DisplayName("When the currency is given, then it must be three letters and is upper-cased")
    void whenCurrencyGiven_thenChecked() {
        Map<String, String> lower = countyRow();
        lower.put("currency", "usd");
        assertEquals("USD", imported(lower).getCurrency());

        Map<String, String> invalid = countyRow();
        invalid.put("currency", "US$");
        assertThrows(IllegalArgumentException.class, () -> importer.accept(record(invalid)));
    }

    @Test
    @DisplayName("When the source has characters outside letters, digits, underscore, dot and dash, then refused")
    void whenSourceMalformed_thenRefused() {
        Map<String, String> row = countyRow();
        row.put("source", "my provider");

        assertTrue(refused(row).startsWith("source: use 2-64 letters, digits, underscore, dot or dash"));
    }
}
