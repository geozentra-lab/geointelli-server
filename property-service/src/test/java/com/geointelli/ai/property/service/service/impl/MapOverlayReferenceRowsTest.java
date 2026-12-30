package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringReader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.enums.IngestionDataset;
import com.geointelli.ai.property.service.service.impl.ReferenceDataRows.RowMapper;

/** Row checks of the map overlay files; the PostGIS side is checked by MapOverlayReferenceDataDatabaseTest. */
class MapOverlayReferenceRowsTest {

    private static final Map<String, String> CRIME = row(
        "place_geoid", "1245000", "state_code", "FL", "data_year", "2025", "agency_ori", "FL0130600",
        "agency_name", "Miami", "population", "498000", "months_reported", "12", "incident_count", "21140",
        "person_offense_count", "5000", "property_offense_count", "15000", "society_offense_count", "2500",
        "source_url", "https://cde.ucr.cjis.gov/LATEST/webapp/#/pages/downloads");

    private static final Map<String, String> COUNTY_PERMITS = permits("COUNTY", "12086", "");

    private static final Map<String, String> PERMIT = row(
        "source_key", "MIAMI_DADE_COUNTY", "permit_number", "2020020472", "county_fips5", "12086",
        "folio", "3050320100320", "issued_on", "2020-01-03", "applied_on", "", "permit_type", "PLUM",
        "application_type", "NEW", "is_new_construction", "true", "residential_commercial", "R",
        "proposed_use_code", "320", "proposed_use", "DUPLEX", "work_description", "NEW DUPLEX",
        "estimated_value", "300000", "square_feet", "3670", "units", "2", "floors", "", "address", "10385 SW 173 TER",
        "city", "MIAMI", "completed_on", "", "source_url", "https://gis-mdc.opendata.arcgis.com/datasets/x");

    private static final Map<String, String> STOP = row(
        "source_key", "MIAMI_DADE_DTPW", "mode", "BUS", "source_stop_id", "1119-2", "name", "SE 13 ST @ BRICKELL AV",
        "county_fips5", "12086", "municipality", "", "zip", "", "is_active", "true", "wheelchair_accessible", "",
        "shelters", "1", "benches", "0", "longitude", "-80.192450", "latitude", "25.761740",
        "source_url", "https://services.arcgis.com/x/FeatureServer/1");

    private static final Map<String, String> ROUTE = row(
        "source_key", "MIAMI_DADE_DTPW", "mode", "COMMUTER_RAIL", "source_route_id", "TRI-RAIL", "short_name", "",
        "name", "Tri-Rail", "county_fips5", "12086", "geom_wkt", "MULTILINESTRING ((-80.25 25.79, -80.24 25.80))",
        "source_url", "https://services.arcgis.com/x/FeatureServer/0");

    private static Map<String, String> row(String... pairs) {
        Map<String, String> row = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) row.put(pairs[i], pairs[i + 1]);
        return row;
    }

    private static Map<String, String> permits(String level, String key, String place) {
        Map<String, String> row = row("geography_level", level, "geography_key", key, "state_fips", "12",
            "county_fips5", "12086", "place_geoid", place, "name", "Miami-Dade County", "period_month", "2025-03-01");
        for (String size : MapOverlayReferenceRows.PERMIT_SIZES) {
            row.put("buildings_" + size, "2");
            row.put("units_" + size, "4");
            row.put("value_" + size, "1000000");
        }
        row.put("imputed", "false");
        row.put("source_file", "co2503c.txt");
        return row;
    }

    private static Map<String, String> with(Map<String, String> row, String column, String value) {
        Map<String, String> copy = new LinkedHashMap<>(row);
        copy.put(column, value);
        return copy;
    }

    private static List<String> map(IngestionDataset dataset, Map<String, String> row) {
        RowMapper mapper = ReferenceDataRows.forDataset(dataset, "12", List.copyOf(row.keySet()), new ObjectMapper());
        String csv = String.join(",", row.keySet()) + "\n"
            + String.join(",", row.values().stream().map(v -> "\"" + v.replace("\"", "\"\"") + "\"").toList()) + "\n";
        try (CSVParser parser = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get()
                .parse(new StringReader(csv))) {
            CSVRecord record = parser.iterator().next();
            List<String> values = mapper.map(record);
            assertEquals(mapper.columns().size(), values.size(), "one value per staging column");
            return values;
        } catch (IOException unreadable) {
            throw new IllegalStateException(unreadable);
        }
    }

    private static void rejected(IngestionDataset dataset, Map<String, String> row, String message) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> map(dataset, row));
        assertTrue(error.getMessage().contains(message), error.getMessage());
    }

    @Test
    @DisplayName("A city crime row keeps its place, agency and counts; another state's place or a bad year is refused")
    void crime() {
        List<String> values = map(IngestionDataset.PLACE_CRIME_RATES, CRIME);
        assertEquals(List.of("1", "1245000", "FL", "2025", "FL0130600", "Miami", "498000", "12", "21140", "5000",
            "15000", "2500", "https://cde.ucr.cjis.gov/LATEST/webapp/#/pages/downloads"), values);

        rejected(IngestionDataset.PLACE_CRIME_RATES, with(CRIME, "place_geoid", "1304000"),
            "not a 7-digit place of the state 12");
        rejected(IngestionDataset.PLACE_CRIME_RATES, with(CRIME, "data_year", "1980"), "data_year must be between");
        rejected(IngestionDataset.PLACE_CRIME_RATES, with(CRIME, "months_reported", "13"), "months_reported");
        rejected(IngestionDataset.PLACE_CRIME_RATES, with(CRIME, "population", "0"), "population");
        rejected(IngestionDataset.PLACE_CRIME_RATES, with(CRIME, "incident_count", "-1"), "incident_count");
        rejected(IngestionDataset.PLACE_CRIME_RATES, with(CRIME, "agency_ori", "Miami PD"), "agency_ori");
    }

    @Test
    @DisplayName("Building permit rows: a county row is keyed by its FIPS, a place row may name a place, months start "
        + "on day 1")
    void buildingPermits() {
        List<String> county = map(IngestionDataset.BUILDING_PERMITS, COUNTY_PERMITS);
        assertEquals("COUNTY", county.get(1));
        assertNull(county.get(5), "a county row has no place");
        assertEquals("2025-03-01", county.get(7));
        assertEquals("1000000", county.get(10), "value_1_unit");
        assertEquals("false", county.get(20));
        assertEquals("co2503c.txt", county.get(21));

        assertEquals("1245000", map(IngestionDataset.BUILDING_PERMITS, permits("PLACE", "126789", "1245000")).get(5));
        assertNull(map(IngestionDataset.BUILDING_PERMITS, permits("PLACE", "126790", "")).get(5),
            "the unincorporated part of a county has no Census place");

        rejected(IngestionDataset.BUILDING_PERMITS, with(COUNTY_PERMITS, "geography_key", "12011"),
            "geography_key must be its county_fips5");
        rejected(IngestionDataset.BUILDING_PERMITS, with(COUNTY_PERMITS, "place_geoid", "1245000"),
            "a COUNTY row has no place_geoid");
        rejected(IngestionDataset.BUILDING_PERMITS, with(COUNTY_PERMITS, "period_month", "2025-03-15"),
            "first day of its month");
        rejected(IngestionDataset.BUILDING_PERMITS, with(COUNTY_PERMITS, "state_fips", "13"), "is not the state 12");
        rejected(IngestionDataset.BUILDING_PERMITS, with(COUNTY_PERMITS, "units_5_plus_units", "-3"),
            "units_5_plus_units");
        rejected(IngestionDataset.BUILDING_PERMITS, with(COUNTY_PERMITS, "imputed", ""), "imputed is required");
    }

    @Test
    @DisplayName("A development permit keeps its folio and codes; empty values are unknown, never zero")
    void developmentPermits() {
        List<String> values = map(IngestionDataset.DEVELOPMENT_PERMITS, PERMIT);
        assertEquals("MIAMI_DADE_COUNTY", values.get(1));
        assertEquals("3050320100320", values.get(4));
        assertEquals("2020-01-03", values.get(5));
        assertNull(values.get(6), "applied_on");
        assertEquals("true", values.get(9));
        assertEquals("300000", values.get(14));
        assertNull(values.get(17), "floors");

        rejected(IngestionDataset.DEVELOPMENT_PERMITS, with(PERMIT, "source_key", "miami-dade"),
            "source_key must be upper-case");
        rejected(IngestionDataset.DEVELOPMENT_PERMITS, with(PERMIT, "issued_on", "01/03/2020"),
            "issued_on must be a yyyy-MM-dd date");
        rejected(IngestionDataset.DEVELOPMENT_PERMITS, with(PERMIT, "county_fips5", "13121"),
            "not a county of the state 12");
        rejected(IngestionDataset.DEVELOPMENT_PERMITS, with(PERMIT, "residential_commercial", "X"),
            "residential_commercial");
        rejected(IngestionDataset.DEVELOPMENT_PERMITS, with(PERMIT, "estimated_value", "-5"),
            "estimated_value must not be negative");
        rejected(IngestionDataset.DEVELOPMENT_PERMITS, with(PERMIT, "work_description", "x".repeat(501)),
            "work_description is longer than 500");
    }

    @Test
    @DisplayName("Transit stops need a known mode and a coordinate; routes need a line WKT")
    void transit() {
        List<String> stop = map(IngestionDataset.TRANSIT_STOPS, STOP);
        assertEquals("1119-2", stop.get(3));
        assertNull(stop.get(9), "wheelchair_accessible unknown");
        assertEquals("-80.192450", stop.get(12));

        rejected(IngestionDataset.TRANSIT_STOPS, with(STOP, "mode", "TRAM"), "mode must be one of");
        rejected(IngestionDataset.TRANSIT_STOPS, with(STOP, "latitude", ""), "latitude is required");
        rejected(IngestionDataset.TRANSIT_STOPS, with(STOP, "latitude", "125.7"), "latitude is out of range");
        rejected(IngestionDataset.TRANSIT_STOPS, with(STOP, "zip", "3313"), "zip must be five digits");

        assertEquals("COMMUTER_RAIL", map(IngestionDataset.TRANSIT_ROUTES, ROUTE).get(2));
        rejected(IngestionDataset.TRANSIT_ROUTES, with(ROUTE, "geom_wkt", "POINT (-80.25 25.79)"),
            "LINESTRING or MULTILINESTRING");
        rejected(IngestionDataset.TRANSIT_ROUTES, with(ROUTE, "name", ""), "name is required");
    }
}
