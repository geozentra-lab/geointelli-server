package com.geointelli.ai.property.service.util;

import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Matches a county name as an import writes it ({@code PalmBeach}, {@code Saint Lucie}, {@code De Soto}) to the county
 * stored by migration V59 under its Census name ({@code Palm Beach}, {@code St. Lucie}, {@code DeSoto}), so an import
 * finds the existing county instead of creating a second one without FIPS code, boundary or crime score.
 * <p>
 * The comparison is the one V42, V46 and V59 use to match county names: no case, spaces or punctuation, and a leading
 * "Saint" equal to "St."; accents are also ignored ({@code Doña Ana} = {@code Dona Ana}). "Richmond city" and
 * "Richmond County" (Virginia) stay different counties.
 */
public final class CountyNames {

    private CountyNames() {
    }

    /** One county of a state as a candidate for {@link #bestMatch}. */
    public record Candidate(long id, String name, boolean hasFipsCode) {
    }

    /**
     * The comparison key of a county name: letters only, lower case, without accents, a leading "saint" written "st".
     *
     * @return the key; empty when the name has no letter
     */
    public static String key(String name) {
        if (name == null) return "";
        String letters = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).trim();
        return letters.replaceFirst("^saint", "st").replaceAll("[^a-z]", "");
    }

    /**
     * The county among the candidates whose name has the same key as {@code county}: the one with a FIPS code first
     * (the county V59 matched to the Census), then the lowest id (the oldest row).
     *
     * @return the id of that county; empty when no candidate has the same key, or the name has no letter
     */
    public static Optional<Long> bestMatch(String county, List<Candidate> candidates) {
        String wanted = key(county);
        if (wanted.isEmpty()) return Optional.empty();
        return candidates.stream()
                .filter(candidate -> wanted.equals(key(candidate.name())))
                .min(Comparator.comparing((Candidate candidate) -> !candidate.hasFipsCode())
                        .thenComparingLong(Candidate::id))
                .map(Candidate::id);
    }
}
