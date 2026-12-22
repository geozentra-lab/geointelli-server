package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Optional;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.geointelli.ai.property.service.entity.CountySubdivision;
import com.geointelli.ai.property.service.exception.ImportRowRejectedException;
import com.geointelli.ai.property.service.repository.CountySubdivisionRepository;

/** SCRUM-226: the town of a properties.csv row, where the county has towns. */
class CsvTownResolverTest {

    private static final long REGION = 8L;
    private static final long FLORIDA_COUNTY = 1L;

    private final CountySubdivisionRepository towns = mock(CountySubdivisionRepository.class);
    private CsvTownResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new CsvTownResolver(towns);
        when(towns.hasTowns(REGION)).thenReturn(true);
    }

    @Test
    void countyWithoutTownsIgnoresTheTownColumns() throws IOException {
        assertThat(resolver.townId(row("town_geoid,town", "0900337000,Hartford"), FLORIDA_COUNTY)).isNull();
        assertThat(resolver.townId(row("folio", "001234"), FLORIDA_COUNTY)).isNull();

        // asked once per county, never a town
        verify(towns).hasTowns(FLORIDA_COUNTY);
        verifyNoMoreInteractions(towns);
    }

    @Test
    void townByCensusCode() throws IOException {
        when(towns.findTownByGeoid(REGION, "0900337000")).thenReturn(Optional.of(town(42L, "Hartford")));

        assertThat(resolver.townId(row("town_geoid", " 0900337000 "), REGION)).isEqualTo(42L);
        assertThat(resolver.townId(row("town_geoid", "0900337000"), REGION)).isEqualTo(42L);

        // looked up once for the file
        verify(towns).findTownByGeoid(REGION, "0900337000");
    }

    @Test
    void townByNameIgnoresCase() throws IOException {
        when(towns.findTownsByName(REGION, "west hartford")).thenReturn(List.of(town(43L, "West Hartford")));

        assertThat(resolver.townId(row("town", "west hartford"), REGION)).isEqualTo(43L);
    }

    @Test
    void codeAndNameOfTheSameTownAreAccepted() throws IOException {
        when(towns.findTownByGeoid(REGION, "0900337000")).thenReturn(Optional.of(town(42L, "Hartford")));

        assertThat(resolver.townId(row("town_geoid,town", "0900337000,HARTFORD"), REGION)).isEqualTo(42L);
    }

    @Test
    void codeAndNameOfDifferentTownsAreRejected() throws IOException {
        when(towns.findTownByGeoid(REGION, "0900337000")).thenReturn(Optional.of(town(42L, "Hartford")));

        assertRejected(row("town_geoid,town", "0900337000,West Hartford"), "UNKNOWN_TOWN",
                "town_geoid 0900337000 is Hartford, not West Hartford");
    }

    @Test
    void missingTownIsRejected() throws IOException {
        String message = "This county assesses property by town: give town_geoid (10-digit Census code) or town";
        assertRejected(row("folio", "100-1"), "TOWN_REQUIRED", message);
        assertRejected(row("folio,town_geoid,town", "100-1, ,"), "TOWN_REQUIRED", message);
    }

    @Test
    void unknownCodeIsRejected() throws IOException {
        when(towns.findTownByGeoid(REGION, "0900999999")).thenReturn(Optional.empty());

        assertRejected(row("town_geoid", "0900999999"), "UNKNOWN_TOWN", "town_geoid 0900999999 is not a town of this county");
        assertRejected(row("town_geoid", "0900999999"), "UNKNOWN_TOWN", "town_geoid 0900999999 is not a town of this county");
        verify(towns, times(1)).findTownByGeoid(REGION, "0900999999");
    }

    @Test
    void unknownNameIsRejected() throws IOException {
        when(towns.findTownsByName(REGION, "Paris")).thenReturn(List.of());

        assertRejected(row("town", "Paris"), "UNKNOWN_TOWN", "town Paris is not a town of this county");
    }

    @Test
    void nameSharedByTwoTownsIsRejected() throws IOException {
        when(towns.findTownsByName(REGION, "Union")).thenReturn(List.of(town(50L, "Union"), town(51L, "Union")));

        assertRejected(row("town", "Union"), "UNKNOWN_TOWN", "Several towns of this county are named Union: give town_geoid");
    }

    private void assertRejected(CSVRecord record, String reason, String message) {
        assertThatThrownBy(() -> resolver.townId(record, REGION))
                .isInstanceOfSatisfying(ImportRowRejectedException.class,
                        rejection -> assertThat(rejection.getReason()).isEqualTo(reason))
                .hasMessage(message);
    }

    private static CSVRecord row(String header, String values) throws IOException {
        return CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get()
                .parse(new StringReader(header + "\n" + values + "\n")).getRecords().get(0);
    }

    private static CountySubdivision town(Long id, String name) {
        CountySubdivision town = new CountySubdivision();
        town.setId(id);
        town.setName(name);
        return town;
    }
}
