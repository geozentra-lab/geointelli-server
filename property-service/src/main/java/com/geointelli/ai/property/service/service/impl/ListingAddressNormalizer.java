package com.geointelli.ai.property.service.service.impl;

import java.util.Locale;
import java.util.Map;

/**
 * Brings the street parts of a listing (SCRUM-119) and of our addresses table to one spelling, so that they can be
 * compared (SCRUM-120): upper case, no punctuation, single spaces, USPS abbreviations for street types and directions,
 * and unit numbers without their designator ("Apt #CU-2" and "CU2" are the same unit). Nothing is guessed: an empty
 * value stays null.
 */
final class ListingAddressNormalizer {

    /** USPS street suffix abbreviations for the common types. */
    private static final Map<String, String> SUFFIXES = Map.ofEntries(
            Map.entry("ALLEY", "ALY"), Map.entry("AVENUE", "AVE"), Map.entry("AV", "AVE"),
            Map.entry("BOULEVARD", "BLVD"), Map.entry("CIRCLE", "CIR"), Map.entry("COURT", "CT"),
            Map.entry("COVE", "CV"), Map.entry("CRESCENT", "CRES"), Map.entry("DRIVE", "DR"),
            Map.entry("EXPRESSWAY", "EXPY"), Map.entry("HIGHWAY", "HWY"), Map.entry("LANE", "LN"),
            Map.entry("LOOP", "LOOP"), Map.entry("PARKWAY", "PKWY"), Map.entry("PLACE", "PL"),
            Map.entry("PLAZA", "PLZ"), Map.entry("POINT", "PT"), Map.entry("ROAD", "RD"), Map.entry("RUN", "RUN"),
            Map.entry("SQUARE", "SQ"), Map.entry("STREET", "ST"), Map.entry("TERRACE", "TER"),
            Map.entry("TRAIL", "TRL"), Map.entry("TURNPIKE", "TPKE"), Map.entry("WAY", "WAY"));

    /** Compass directions. */
    private static final Map<String, String> DIRECTIONS = Map.of(
            "NORTH", "N", "SOUTH", "S", "EAST", "E", "WEST", "W",
            "NORTHEAST", "NE", "NORTHWEST", "NW", "SOUTHEAST", "SE", "SOUTHWEST", "SW");

    /** Words that only announce a unit number. */
    private static final String UNIT_DESIGNATORS = "^(APARTMENT|APT|UNIT|SUITE|STE|BLDG|BUILDING|NO|NUMBER|#)+";

    private ListingAddressNormalizer() {
    }

    /** Upper case, letters, digits and single spaces only; null when nothing is left. */
    static String text(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 ]", " ").trim().replaceAll(" +", " ");
        return cleaned.isEmpty() ? null : cleaned;
    }

    /** A street name: cleaned, and a trailing street type or direction word abbreviated ("OCEAN DRIVE" = "OCEAN DR"). */
    static String streetName(String value) {
        String cleaned = text(value);
        if (cleaned == null) {
            return null;
        }
        String[] words = cleaned.split(" ");
        for (int i = 0; i < words.length; i++) {
            words[i] = DIRECTIONS.getOrDefault(words[i], words[i]);
        }
        return String.join(" ", words);
    }

    /** A street type ("Drive", "DR", "Dr." give "DR"); null when empty. */
    static String suffix(String value) {
        String cleaned = text(value);
        return cleaned == null ? null : SUFFIXES.getOrDefault(cleaned, cleaned);
    }

    /** A direction ("North", "N", "n." give "N"); null when empty. */
    static String direction(String value) {
        String cleaned = text(value);
        return cleaned == null ? null : DIRECTIONS.getOrDefault(cleaned, cleaned);
    }

    /**
     * A unit number without its designator, spaces or hyphens, and without leading zeros in a numeric unit: "Apt #CU-2"
     * gives "CU2", "Unit 0105" gives "105". Null when empty.
     */
    static String unit(String value) {
        String cleaned = text(value);
        if (cleaned == null) {
            return null;
        }
        String compact = cleaned.replace(" ", "").replaceFirst(UNIT_DESIGNATORS, "");
        if (compact.matches("[0-9]+")) {
            compact = compact.replaceFirst("^0+(?=.)", "");
        }
        return compact.isEmpty() ? null : compact;
    }

    /** The leading house number of a listing's street number ("400", "400A" give 400); null when there is none. */
    static Integer houseNumber(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        int end = 0;
        while (end < trimmed.length() && Character.isDigit(trimmed.charAt(end))) {
            end++;
        }
        if (end == 0 || end > 9) {
            return null;
        }
        // "400-402" is a range, not one house number
        if (end < trimmed.length() && trimmed.charAt(end) == '-') {
            return null;
        }
        return Integer.valueOf(trimmed.substring(0, end));
    }

    /** The first 5 digits of a ZIP or ZIP+4 ("33160-0000" gives "33160"); null when they are not 5 digits. */
    static String zip5(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() >= 5 && trimmed.substring(0, 5).matches("[0-9]{5}") ? trimmed.substring(0, 5) : null;
    }
}
