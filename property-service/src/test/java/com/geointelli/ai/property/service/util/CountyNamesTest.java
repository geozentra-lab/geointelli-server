package com.geointelli.ai.property.service.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.geointelli.ai.property.service.util.CountyNames.Candidate;

class CountyNamesTest {

    @ParameterizedTest(name = "{0} = {1}")
    @DisplayName("Import spellings have the key of the Census name")
    @CsvSource(delimiter = '|', value = {
            "PalmBeach        | Palm Beach",
            "palm-beach       | Palm Beach",
            "SantaRosa        | Santa Rosa",
            "Saint Lucie      | St. Lucie",
            "St Lucie         | St. Lucie",
            "ST. LUCIE        | St. Lucie",
            "Sainte Genevieve | Ste. Genevieve",
            "De Soto          | DeSoto",
            "Miami Dade       | Miami-Dade",
            "Dona Ana         | Doña Ana",
            "' Orange '       | Orange"
    })
    void importSpellingsMatchCensusNames(String imported, String census) {
        assertEquals(CountyNames.key(census), CountyNames.key(imported));
    }

    @Test
    @DisplayName("Different counties keep different keys")
    void differentCountiesStayApart() {
        assertNotEquals(CountyNames.key("Richmond city"), CountyNames.key("Richmond County"));
        assertNotEquals(CountyNames.key("St. Johns"), CountyNames.key("St. Lucie"));
        // "St" only at the start: Stanislaus and Saint Anislaus would be the same key, but no such pair exists
        assertEquals("stanislaus", CountyNames.key("Stanislaus"));
        assertEquals("", CountyNames.key(" 123 "));
        assertEquals("", CountyNames.key(null));
    }

    @Test
    @DisplayName("The county with a FIPS code wins, then the oldest; no match or no letter gives nothing")
    void bestMatchPrefersFipsThenOldest() {
        List<Candidate> florida = List.of(
                new Candidate(40, "PalmBeach", false),
                new Candidate(50, "Palm Beach", true),
                new Candidate(60, "Palm  Beach", true),
                new Candidate(70, "Orange", false));

        assertEquals(Optional.of(50L), CountyNames.bestMatch("palm beach", florida));
        assertEquals(Optional.of(70L), CountyNames.bestMatch("ORANGE", florida));
        assertEquals(Optional.of(40L), CountyNames.bestMatch("PalmBeach",
                List.of(new Candidate(41, "Palm Beach", false), new Candidate(40, "PalmBeach", false))));
        assertEquals(Optional.empty(), CountyNames.bestMatch("Broward", florida));
        assertEquals(Optional.empty(), CountyNames.bestMatch(" - ", florida));
    }
}
