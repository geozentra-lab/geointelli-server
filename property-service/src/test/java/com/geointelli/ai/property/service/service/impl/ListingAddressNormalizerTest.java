package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The spelling rules that let a listing's street (SCRUM-119) be compared with our addresses (SCRUM-120), with the
 * formats stored by the county imports. No database.
 */
class ListingAddressNormalizerTest {

    @ParameterizedTest(name = "{0} gives {1}")
    @CsvSource({
            "1st, 1", "2nd, 2", "3rd, 3", "4th, 4", "8th, 8", "8TH, 8", "8, 8", "08, 8",
            "11th, 11", "12th, 12", "13th, 13", "21st, 21", "22nd, 22", "23rd, 23", "101st, 101", "102nd, 102",
            "First, 1", "SECOND, 2", "third, 3", "Fourth, 4", "Fifth, 5", "Sixth, 6", "Seventh, 7", "Eighth, 8",
            "Ninth, 9", "Tenth, 10"})
    @DisplayName("When a street is numbered, then the ordinal ending or the spelled-out word gives the bare number")
    void whenNumbered_thenBareNumber(String name, String expected) {
        assertEquals(expected, ListingAddressNormalizer.streetName(name));
    }

    @Test
    @DisplayName("When the county stores the numbered street as a bare number or with TH, then it equals the listing's")
    void whenCountyFormats_thenSameStreet() {
        // Listing (Realtor.com): direction SW, name "8th", suffix "St"
        String listing = ListingAddressNormalizer.streetName("8th");
        // Miami-Dade "1000 SW 8 ST": prefix SW, name 8, suffix ST
        assertEquals(listing, ListingAddressNormalizer.streetName("8"));
        // Palm Beach: name 8TH
        assertEquals(listing, ListingAddressNormalizer.streetName("8TH"));
        // Broward "1000 NE 3 STREET": prefix NE, name 3, suffix STREET; listing "NE 3rd St"
        assertEquals(ListingAddressNormalizer.streetName("3rd"), ListingAddressNormalizer.streetName("3"));
        assertEquals(ListingAddressNormalizer.suffix("St"), ListingAddressNormalizer.suffix("STREET"));
        assertEquals(ListingAddressNormalizer.direction("SW"), ListingAddressNormalizer.direction("Southwest"));
    }

    @Test
    @DisplayName("When a word only looks like an ordinal, or two numbers differ, then the street is not changed")
    void whenNotOrdinal_thenUnchanged() {
        assertEquals("OCEAN", ListingAddressNormalizer.streetName("Ocean"));
        assertEquals("ST JAMES", ListingAddressNormalizer.streetName("St. James"));
        assertEquals("1STAR", ListingAddressNormalizer.streetName("1star"));
        assertEquals("0", ListingAddressNormalizer.streetName("0"));
        assertNotEquals(ListingAddressNormalizer.streetName("8th"), ListingAddressNormalizer.streetName("18th"));
    }

    @Test
    @DisplayName("When a street type ends a name of several words, then it is abbreviated: Ocean Drive = OCEAN DR")
    void whenTypeInName_thenAbbreviated() {
        assertEquals("OCEAN DR", ListingAddressNormalizer.streetName("Ocean Drive"));
        assertEquals("OCEAN DR", ListingAddressNormalizer.streetName("OCEAN DR"));
        assertEquals("N RIVER DR", ListingAddressNormalizer.streetName("North River Drive"));
        assertEquals("NW 5", ListingAddressNormalizer.streetName("N.W. 5th"));
        // one word alone is the name itself, never a street type
        assertEquals("PLAZA", ListingAddressNormalizer.streetName("Plaza"));
    }

    @Test
    @DisplayName("When a street type is spelled out, then it gives the USPS abbreviation, CAUSEWAY, ISLE, MANOR too")
    void whenSuffix_thenUspsAbbreviation() {
        assertEquals("DR", ListingAddressNormalizer.suffix("Drive"));
        assertEquals("DR", ListingAddressNormalizer.suffix("Dr."));
        assertEquals("AVE", ListingAddressNormalizer.suffix("AV"));
        assertEquals("CSWY", ListingAddressNormalizer.suffix("Causeway"));
        assertEquals("CSWY", ListingAddressNormalizer.suffix("CSWY"));
        assertEquals("ISLE", ListingAddressNormalizer.suffix("Isle"));
        assertEquals("MNR", ListingAddressNormalizer.suffix("MANOR"));
        assertNull(ListingAddressNormalizer.suffix(" . "));
    }

    @ParameterizedTest(name = "{0} gives {1}")
    @CsvSource({"N, N", "north, N", "n., N", "N.W., NW", "n.w., NW", "N W, NW", "North West, NW", "Northwest, NW",
            "S.E., SE", "SW, SW"})
    @DisplayName("When a direction is written in any form, then it gives the abbreviation")
    void whenDirection_thenAbbreviation(String value, String expected) {
        assertEquals(expected, ListingAddressNormalizer.direction(value));
    }

    @Test
    @DisplayName("When text has dotted initials or other punctuation, then initials are joined and the rest is a space")
    void whenPunctuation_thenCleaned() {
        assertEquals("SW 8TH ST", ListingAddressNormalizer.text("S.W. 8th St."));
        assertEquals("US 1", ListingAddressNormalizer.text("U.S. 1"));
        assertEquals("ST PETERSBURG", ListingAddressNormalizer.text("St. Petersburg"));
        assertEquals("MT VERNON", ListingAddressNormalizer.text("Mt.Vernon"));
        assertNull(ListingAddressNormalizer.text("  -- "));
        assertNull(ListingAddressNormalizer.text(null));
    }

    @Test
    @DisplayName("When a unit has a designator, spaces, hyphens or leading zeros, then only the unit number is kept")
    void whenUnit_thenNumberOnly() {
        assertEquals("CU2", ListingAddressNormalizer.unit("Apt #CU-2"));
        assertEquals("105", ListingAddressNormalizer.unit("Unit 0105"));
        assertEquals("2", ListingAddressNormalizer.unit("# 2"));
        assertNull(ListingAddressNormalizer.unit("Apt"));
        assertNull(ListingAddressNormalizer.unit(null));
    }

    @Test
    @DisplayName("When a house number has letters or is a range, then the leading number is kept or nothing")
    void whenHouseNumber_thenLeadingNumber() {
        assertEquals(400, ListingAddressNormalizer.houseNumber("400"));
        assertEquals(400, ListingAddressNormalizer.houseNumber(" 400A "));
        assertNull(ListingAddressNormalizer.houseNumber("400-402"));
        assertNull(ListingAddressNormalizer.houseNumber("A1"));
        assertNull(ListingAddressNormalizer.houseNumber("1234567890"));
        assertNull(ListingAddressNormalizer.houseNumber(null));
    }

    @Test
    @DisplayName("When a ZIP has the +4 part, then its first 5 digits are kept; fewer digits give nothing")
    void whenZip_thenFiveDigits() {
        assertEquals("33160", ListingAddressNormalizer.zip5("33160-0000"));
        assertEquals("06001", ListingAddressNormalizer.zip5("06001"));
        assertNull(ListingAddressNormalizer.zip5("3316"));
        assertNull(ListingAddressNormalizer.zip5(null));
    }
}
