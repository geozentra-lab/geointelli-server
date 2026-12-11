package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.geointelli.ai.property.service.service.impl.SaleQualificationMapping.Decision;

/** The reviewed sale qualification mapping of SCRUM-220: its file, its lookup and its validation. */
class SaleQualificationMappingTest {

    private static final SaleQualificationMapping MAPPING = SaleQualificationMapping.load();
    private static final String HEADER = "county_fips,code,description_prefix,decision,reason\n";

    private static SaleQualificationMapping parse(String rows) {
        return SaleQualificationMapping.parse((HEADER + rows).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Every (county, code) pair of the sales since 2023 has a code rule")
    void everySeenPairIsMapped() throws IOException {
        List<String> missing = new ArrayList<>();
        int pairs = 0;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("market/sale-codes-seen.csv")) {
            assertNotNull(in);
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.startsWith("#") || line.startsWith("county_fips") || line.isBlank()) continue;
                String[] cells = line.split(",");
                pairs++;
                if (MAPPING.codeRule(cells[0], cells[1]) == null) missing.add(cells[0] + " '" + cells[1] + "'");
            }
        }
        assertEquals(994, pairs);
        assertTrue(missing.isEmpty(), "unmapped: " + missing);
    }

    @Test
    @DisplayName("The file loads with its summary and a 12-digit version")
    void loadsWithSummary() {
        assertTrue(MAPPING.version().matches("[0-9a-f]{12}"));
        assertEquals(37, MAPPING.summary().get("QUALIFIED"));
        assertEquals(10, MAPPING.summary().get("MULTI_PARCEL"));
        assertEquals(161, MAPPING.summary().get("EXCLUDED"));
        assertEquals(12, MAPPING.summary().get("DESCRIPTION_RULES"));
        assertTrue(MAPPING.qualifiedCodes().containsAll(List.of("01", "02", "Q", "Y", "X", "W1", "0001")));
        assertFalse(MAPPING.qualifiedCodes().contains("U"));
    }

    @Test
    @DisplayName("A Florida DOR code applies to every Florida county, not to Maricopa; a county rule wins over it")
    void floridaCodesAndCountyRules() {
        assertEquals(Decision.QUALIFIED, MAPPING.decide("12086", "01", null));
        assertEquals(Decision.QUALIFIED, MAPPING.decide("12001", "02", null));
        assertEquals(Decision.EXCLUDED, MAPPING.decide("12099", "03", null), "DOR 03: property changed since");
        assertEquals(Decision.MULTI_PARCEL, MAPPING.decide("12011", "05", null));
        assertEquals(Decision.EXCLUDED, MAPPING.decide("12011", "11", null));
        assertEquals(Decision.EXCLUDED, MAPPING.decide("12011", "37", null));
        assertNull(MAPPING.decide("04013", "01", null), "DOR codes are Florida's");
        assertNull(MAPPING.decide("12086", "ZZ", null));
        assertEquals(Decision.QUALIFIED, MAPPING.decide("12003", "1", null), "Baker writes DOR 01 as 1");
        assertNull(MAPPING.decide("12086", "1", null));
        assertEquals(Decision.QUALIFIED, MAPPING.decide("04013", "X", null));
        assertEquals(Decision.QUALIFIED, MAPPING.decide("04013", "W1", null));
        assertEquals(Decision.MULTI_PARCEL, MAPPING.decide("04013", "W16", null));
        assertEquals(Decision.EXCLUDED, MAPPING.decide("12053", "X", null), "Hernando X: median $100");
        assertEquals(Decision.EXCLUDED, MAPPING.decide("12086", "U", null));
        assertEquals(Decision.QUALIFIED, MAPPING.decide("12021", "Y", null));
        assertEquals(Decision.EXCLUDED, MAPPING.decide("12021", "N", null));
        assertEquals(Decision.EXCLUDED, MAPPING.decide("12107", "00 I", null), "uncertain codes are excluded");
    }

    @Test
    @DisplayName("A description rule makes a qualified code stricter, never looser, and ignores case and spaces")
    void descriptionRules() {
        assertEquals(Decision.QUALIFIED, MAPPING.decide("12086", "Q", "Qual by exam of deed"));
        assertEquals(Decision.MULTI_PARCEL, MAPPING.decide("12086", "Q", "  Qual on DOS, multi-parcel sale"));
        assertEquals(Decision.EXCLUDED,
                MAPPING.decide("12086", "Q", "Qual on DOS, but significant phy change since time of transfer"));
        assertEquals(Decision.MULTI_PARCEL, MAPPING.decide("12011", "Q",
                "Arm's length transaction transferring multiple parcels with multiple prices"));
        assertEquals(Decision.EXCLUDED, MAPPING.decide("12105", "Q",
                "Arm's length transaction at time of transfer, but the physical or legal characteristics changed"));
        assertEquals(Decision.QUALIFIED, MAPPING.decide("12011", "Q", "Qualified distressed sale"));
        assertEquals(Decision.QUALIFIED, MAPPING.decide("12011", "Q", null));
        assertEquals(Decision.MULTI_PARCEL, MAPPING.decide("12001", "Q", "QUALIFIED, MULTI TRANS"));
        assertEquals(Decision.QUALIFIED, MAPPING.decide("12011", "Q", "qualified, multi trans"),
                "an Alachua wording is Alachua's");
        assertEquals(Decision.EXCLUDED, MAPPING.decide("12086", "U",
                "Arm's length transaction transferring multiple parcels"), "an excluded code stays excluded");
    }

    @Test
    @DisplayName("Comments, quotes and spaces are read; the rules of a small file are applied in the same way")
    void parsesSmallFile() {
        SaleQualificationMapping mapping = parse("""
                # a comment
                *,01,,QUALIFIED,"DOR 01, qualified"
                12086, Q ,,QUALIFIED,qualified
                12086,Q,Multi,MULTI_PARCEL,several parcels
                *,*,changed,EXCLUDED,changed since
                """);
        assertEquals(Decision.QUALIFIED, mapping.decide("12086", "Q", "single"));
        assertEquals(Decision.MULTI_PARCEL, mapping.decide("12086", "Q", "multi-parcel"));
        assertEquals(Decision.EXCLUDED, mapping.decide("12086", "01", "Changed since the sale"));
        assertEquals("DOR 01, qualified", mapping.codeRule("12011", "01").reason());
    }

    @Test
    @DisplayName("An invalid file is refused with the rule that is wrong")
    void refusesInvalidFiles() {
        assertThrows(IllegalArgumentException.class, () -> parse("12086,Q,deed,QUALIFIED,may not qualify\n"));
        assertThrows(IllegalArgumentException.class, () -> parse("12086,Q,,QUALIFIED,a\n12086,Q,,EXCLUDED,b\n"));
        assertThrows(IllegalArgumentException.class, () -> parse("1208,Q,,QUALIFIED,a\n"));
        assertThrows(IllegalArgumentException.class, () -> parse("12086,Q,,MAYBE,a\n"));
        assertThrows(IllegalArgumentException.class, () -> parse("12086,,,EXCLUDED,blank code\n"));
        assertThrows(IllegalArgumentException.class, () -> parse("12086,*,,EXCLUDED,any code\n"));
        assertThrows(IllegalArgumentException.class, () -> parse("12086,Q,,EXCLUDED,\n"));
        assertThrows(IllegalArgumentException.class, () -> parse("12086,Q,,EXCLUDED\n"));
        assertThrows(IllegalArgumentException.class, () -> SaleQualificationMapping.parse(
                "fips,code,decision\n12086,Q,QUALIFIED\n".getBytes(StandardCharsets.UTF_8)));
    }
}
