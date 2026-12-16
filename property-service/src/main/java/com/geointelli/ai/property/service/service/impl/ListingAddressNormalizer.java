package com.geointelli.ai.property.service.service.impl;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Brings the street parts of a listing (SCRUM-119) and of our addresses table to one spelling, so that they can be
 * compared (SCRUM-120): upper case, no punctuation, single spaces, USPS abbreviations for street types and directions,
 * numbered streets as a bare number (Miami-Dade stores "SW 8 ST", Palm Beach "8TH", a listing says "SW 8th St": all
 * are street "8"), and unit numbers without their designator ("Apt #CU-2" and "CU2" are the same unit). Nothing is
 * guessed: an empty value stays null.
 */
final class ListingAddressNormalizer {

    /** USPS street suffix abbreviations for the common types. */
    private static final Map<String, String> SUFFIXES = Map.ofEntries(
            Map.entry("ALLEY", "ALY"), Map.entry("AVENUE", "AVE"), Map.entry("AV", "AVE"),
            Map.entry("BOULEVARD", "BLVD"), Map.entry("CAUSEWAY", "CSWY"), Map.entry("CIRCLE", "CIR"),
            Map.entry("COURT", "CT"), Map.entry("COVE", "CV"), Map.entry("CRESCENT", "CRES"),
            Map.entry("DRIVE", "DR"), Map.entry("EXPRESSWAY", "EXPY"), Map.entry("HIGHWAY", "HWY"),
            Map.entry("ISLE", "ISLE"), Map.entry("LANE", "LN"), Map.entry("LOOP", "LOOP"),
            Map.entry("MANOR", "MNR"), Map.entry("PARKWAY", "PKWY"), Map.entry("PLACE", "PL"),
            Map.entry("PLAZA", "PLZ"), Map.entry("POINT", "PT"), Map.entry("ROAD", "RD"), Map.entry("RUN", "RUN"),
            Map.entry("SQUARE", "SQ"), Map.entry("STREET", "ST"), Map.entry("TERRACE", "TER"),
            Map.entry("TRAIL", "TRL"), Map.entry("TURNPIKE", "TPKE"), Map.entry("WAY", "WAY"));

    /** Compass directions. */
    private static final Map<String, String> DIRECTIONS = Map.of(
            "NORTH", "N", "SOUTH", "S", "EAST", "E", "WEST", "W",
            "NORTHEAST", "NE", "NORTHWEST", "NW", "SOUTHEAST", "SE", "SOUTHWEST", "SW");

    /** A numbered street with its ordinal ending: "1ST", "2ND", "3RD", "8TH", "11TH", "21ST", "102ND". */
    private static final Pattern ORDINAL = Pattern.compile("([0-9]+)(ST|ND|RD|TH)");

    /** Numbered streets spelled out, first to tenth. */
    private static final Map<String, String> ORDINAL_WORDS = Map.of(
            "FIRST", "1", "SECOND", "2", "THIRD", "3", "FOURTH", "4", "FIFTH", "5",
            "SIXTH", "6", "SEVENTH", "7", "EIGHTH", "8", "NINTH", "9", "TENTH", "10");

    /** A letter, then a period, before a single letter: the "N." of "N.W." or the "U." of "U.S.". */
    private static final Pattern DOTTED_INITIAL = Pattern.compile("(?<![A-Z])([A-Z])\\.(?=[A-Z](?![A-Z]))");

    /** Words that only announce a unit number. */
    private static final String UNIT_DESIGNATORS = "^(APARTMENT|APT|UNIT|SUITE|STE|BLDG|BUILDING|NO|NUMBER|#)+";

    private ListingAddressNormalizer() {
    }

    /**
     * Upper case, letters, digits and single spaces only, dotted initials joined ("N.W." gives "NW"); null when nothing
     * is left.
     */
    static String text(String value) {
        if (value == null) {
            return null;
        }
        String upper = value.toUpperCase(Locale.ROOT);
        String cleaned = DOTTED_INITIAL.matcher(upper).replaceAll("$1").replaceAll("[^A-Z0-9 ]", " ").trim()
                .replaceAll(" +", " ");
        return cleaned.isEmpty() ? null : cleaned;
    }

    /**
     * A street name: cleaned, direction words abbreviated ("NORTH" gives "N"), a numbered street as its bare number
     * ("8TH", "EIGHTH" and "08" give "8"), and the last word, when there are several, abbreviated if it is a street
     * type ("OCEAN DRIVE" gives "OCEAN DR").
     */
    static String streetName(String value) {
        String cleaned = text(value);
        if (cleaned == null) {
            return null;
        }
        String[] words = cleaned.split(" ");
        for (int i = 0; i < words.length; i++) {
            words[i] = number(DIRECTIONS.getOrDefault(words[i], words[i]));
        }
        int last = words.length - 1;
        if (last > 0) {
            words[last] = SUFFIXES.getOrDefault(words[last], words[last]);
        }
        return String.join(" ", words);
    }

    /** A numbered street word as its bare number without leading zeros; any other word unchanged. */
    private static String number(String word) {
        Matcher ordinal = ORDINAL.matcher(word);
        String digits = ordinal.matches() ? ordinal.group(1) : ORDINAL_WORDS.getOrDefault(word, word);
        return digits.matches("[0-9]+") ? digits.replaceFirst("^0+(?=.)", "") : digits;
    }

    /** A street type ("Drive", "DR", "Dr." give "DR"); null when empty. */
    static String suffix(String value) {
        String cleaned = text(value);
        return cleaned == null ? null : SUFFIXES.getOrDefault(cleaned, cleaned);
    }

    /** A direction ("North", "N", "n." give "N"; "N.W.", "N W" and "North West" give "NW"); null when empty. */
    static String direction(String value) {
        String cleaned = text(value);
        if (cleaned == null) {
            return null;
        }
        String compact = cleaned.replace(" ", "");
        return DIRECTIONS.getOrDefault(compact, compact);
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
