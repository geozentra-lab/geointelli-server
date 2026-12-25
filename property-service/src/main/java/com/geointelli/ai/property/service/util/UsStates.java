package com.geointelli.ai.property.service.util;

import java.util.Locale;
import java.util.Optional;

/**
 * The U.S. states, the District of Columbia and the five inhabited territories, by two-letter USPS code and name. The
 * one shared list: counties are created for these states (CountyServiceImpl), market evidence rows must name one
 * (MarketEvidenceImportServiceImpl) and a realtor license must be from one (RealtorLicenseVerificationServiceImpl).
 */
public final class UsStates {

    /** One entry of the list: the two-letter code and the name. */
    public record UsState(String code, String name) {
    }

    private static final UsState[] ALL = {
        state("AL", "Alabama"), state("AK", "Alaska"), state("AZ", "Arizona"), state("AR", "Arkansas"),
        state("CA", "California"), state("CO", "Colorado"), state("CT", "Connecticut"), state("DE", "Delaware"),
        state("FL", "Florida"), state("GA", "Georgia"), state("HI", "Hawaii"), state("ID", "Idaho"),
        state("IL", "Illinois"), state("IN", "Indiana"), state("IA", "Iowa"), state("KS", "Kansas"),
        state("KY", "Kentucky"), state("LA", "Louisiana"), state("ME", "Maine"), state("MD", "Maryland"),
        state("MA", "Massachusetts"), state("MI", "Michigan"), state("MN", "Minnesota"), state("MS", "Mississippi"),
        state("MO", "Missouri"), state("MT", "Montana"), state("NE", "Nebraska"), state("NV", "Nevada"),
        state("NH", "New Hampshire"), state("NJ", "New Jersey"), state("NM", "New Mexico"), state("NY", "New York"),
        state("NC", "North Carolina"), state("ND", "North Dakota"), state("OH", "Ohio"), state("OK", "Oklahoma"),
        state("OR", "Oregon"), state("PA", "Pennsylvania"), state("RI", "Rhode Island"), state("SC", "South Carolina"),
        state("SD", "South Dakota"), state("TN", "Tennessee"), state("TX", "Texas"), state("UT", "Utah"),
        state("VT", "Vermont"), state("VA", "Virginia"), state("WA", "Washington"), state("WV", "West Virginia"),
        state("WI", "Wisconsin"), state("WY", "Wyoming"), state("DC", "District of Columbia"),
        state("AS", "American Samoa"), state("GU", "Guam"), state("MP", "Northern Mariana Islands"),
        state("PR", "Puerto Rico"), state("VI", "U.S. Virgin Islands")
    };

    private UsStates() {
    }

    private static UsState state(String code, String name) {
        return new UsState(code, name);
    }

    /**
     * Whether the value is one of the two-letter codes of the list, in any case.
     *
     * @param code the code to check; {@code null} is not a code
     * @return {@code true} for {@code FL}, {@code fl} or {@code PR}; {@code false} for {@code ZZ} or {@code Florida}
     */
    public static boolean isCode(String code) {
        return code != null && byCode(code).isPresent();
    }

    /**
     * The entry of a two-letter code, in any case.
     *
     * @param code the code
     * @return the entry; empty when the code is not in the list
     */
    public static Optional<UsState> byCode(String code) {
        if (code == null) return Optional.empty();
        String key = code.trim().toUpperCase(Locale.ROOT);
        for (UsState entry : ALL) {
            if (entry.code().equals(key)) return Optional.of(entry);
        }
        return Optional.empty();
    }

    /**
     * The entry whose code or name equals the value, in any case ({@code FL}, {@code florida}).
     *
     * @param codeOrName a two-letter code or a full name
     * @return the entry; empty when neither matches
     */
    public static Optional<UsState> byCodeOrName(String codeOrName) {
        if (codeOrName == null) return Optional.empty();
        String value = codeOrName.trim();
        for (UsState entry : ALL) {
            if (entry.code().equalsIgnoreCase(value) || entry.name().equalsIgnoreCase(value)) return Optional.of(entry);
        }
        return Optional.empty();
    }

    /** @return how many states, districts and territories the list holds (56) */
    public static int count() {
        return ALL.length;
    }
}
