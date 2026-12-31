package com.geointelli.ai.property.service.enums;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Amenity filters of the property search, read from the extra features the county property appraiser publishes
 * ({@code extra_features.description}, free text such as "POOL - RESIDENTIAL" or "GARAGE 2 VEHICLE"). A property
 * has the amenity when one of its descriptions, in upper case, contains a match of {@link #include()} and none of
 * {@link #exclude()}. The amenity index (migration V78) is filled with these rules.
 *
 * <p>The patterns were chosen from the 3,270 distinct descriptions on RDS that mention one of these amenities
 * (December 2026). They are written in the syntax PostgreSQL's {@code regexp_like} and H2's (Java's) share: no
 * {@code \b}, no lookaround, so a word boundary is spelled {@code (^|[^A-Z])}.
 */
public enum Amenity {
    /**
     * POOL anywhere except as the end of WHIRLPOOL: "SWIMMING POOL", "SWPOOL", "IGPOOL VINYL", "POOL DECK",
     * "WHIRLPOOL - ATTACHED TO POOL"; not "WHIRLPOOL" alone.
     */
    POOL("hasPool", "(^|[^L])POOL", null),
    /** The words SPA or SPAS, JACUZZI, HOT TUB, WHIRLPOOL; not "PARKING SPACE" nor an indoor "WHIRLPOOL BATH TUB". */
    SPA("hasSpa", "(^|[^A-Z])SPAS?($|[^A-Z])|JACUZZI|HOT ?TUB|WHIRLPOOL", "BATH|WHIRLPOOL TUB"),
    /** GARAGE, attached or detached; not a "PARKING GARAGE", the structure of a commercial building. */
    GARAGE("hasGarage", "GARAGE", "PARKING GARAGE"),
    /** "FIREPLACE", "FIREPLACE PREFAB", "FIREPL", "FIRE PLACE"; not a non-functioning one. */
    FIREPLACE("hasFireplace", "FIRE ?PL", "NON-?FUNCT"),
    /** A boat dock, lift, slip or house; not a "LOADING DOCK" of a commercial building. */
    DOCK("hasDock", "DOCK|BOAT ?(LIFT|LFT|SLIP|HOUSE|HSE)", "LOADING|DOCK LEVEL");

    private final String parameter;
    private final String include;
    private final String exclude;
    private final Pattern includePattern;
    private final Pattern excludePattern;

    Amenity(String parameter, String include, String exclude) {
        this.parameter = parameter;
        this.include = include;
        this.exclude = exclude;
        this.includePattern = Pattern.compile(include);
        this.excludePattern = exclude == null ? null : Pattern.compile(exclude);
    }

    /** The search parameter that filters by this amenity, for example {@code hasPool}. */
    public String parameter() { return parameter; }

    /** Pattern a description, in upper case, must contain a match of. */
    public String include() { return include; }

    /** Pattern a matching description, in upper case, must not contain a match of; null when there is none. */
    public String exclude() { return exclude; }

    /**
     * Whether this description shows the amenity, by the rules the search applies in SQL.
     *
     * @param description an extra feature description as the county writes it; null shows nothing
     */
    public boolean shownBy(String description) {
        if (description == null) return false;
        String text = description.toUpperCase(Locale.ROOT);
        return includePattern.matcher(text).find()
            && (excludePattern == null || !excludePattern.matcher(text).find());
    }
}
