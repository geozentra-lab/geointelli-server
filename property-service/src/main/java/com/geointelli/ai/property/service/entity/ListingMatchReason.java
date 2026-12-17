package com.geointelli.ai.property.service.entity;

/**
 * Why a listing is not linked, or no longer clearly linked, to a property (SCRUM-120). The reasons separate missing
 * reference data (county, town, the property's town) from listings for which no property exists.
 */
public enum ListingMatchReason {
    // ---- UNRESOLVED: reference data or location missing ----
    /** The listing's county FIPS is not in our counties table. */
    COUNTY_NOT_FOUND(Category.REFERENCE_DATA_MISSING),
    /** The listing has neither a usable street address (number and name) nor coordinates. */
    LISTING_LOCATION_MISSING(Category.LISTING_DATA_MISSING),
    /** Town-scoped county (Connecticut planning region) without any town in county_subdivisions. */
    TOWN_REFERENCE_MISSING(Category.REFERENCE_DATA_MISSING),
    /** Town-scoped county and the listing gives no evidence that can identify the assessing town. */
    TOWN_EVIDENCE_MISSING(Category.LISTING_DATA_MISSING),
    /**
     * A candidate property of a town-scoped county has no assessing town (properties.subdivision_id empty), or refers
     * to a nested borough or city instead of a town.
     */
    PROPERTY_TOWN_MISSING(Category.REFERENCE_DATA_MISSING),

    // ---- AMBIGUOUS: evidence that does not select one property ----
    /** The evidence points to properties in different towns of the region. */
    TOWN_CONFLICT(Category.AMBIGUOUS_EVIDENCE),
    /** A candidate property's town belongs to another county or region than the listing's. */
    TOWN_OUTSIDE_REGION(Category.AMBIGUOUS_EVIDENCE),
    /**
     * The address matches several properties (for example a condominium building without a unit number), or a listing
     * without a unit matches a building whose units are properties of their own.
     */
    SEVERAL_PROPERTIES(Category.AMBIGUOUS_EVIDENCE),
    /**
     * More than 500 properties have the listing's house number (in its county; ZIP too when it has one), or own a
     * parcel under its point: they were not all read, so the listing is not linked.
     */
    TOO_MANY_CANDIDATES(Category.AMBIGUOUS_EVIDENCE),
    /** The address points to one property and the parcel under the listing's coordinates to another one. */
    EVIDENCE_CONFLICT(Category.AMBIGUOUS_EVIDENCE),
    /** Only the parcel under the listing's coordinates matches; a parcel alone is not enough to link. */
    PARCEL_ONLY(Category.AMBIGUOUS_EVIDENCE),

    // ---- UNMATCHED ----
    /** No property at the listing's address or under its coordinates. */
    NO_PROPERTY(Category.NO_PROPERTY_MATCH),

    // ---- CONFLICT ----
    /** The listing is linked, and the latest run points to another outcome; the link is kept. */
    EXISTING_LINK_CONFLICT(Category.LINK_CONFLICT);

    /**
     * The group a reason belongs to in the coverage report: missing reference data (ours) or listing data (the
     * source's) is told apart from a listing for which no property exists.
     */
    public enum Category {
        /** Our county, town or property town reference is missing. */
        REFERENCE_DATA_MISSING,
        /** The listing lacks the location data needed. */
        LISTING_DATA_MISSING,
        /** No property at the listing's location. */
        NO_PROPERTY_MATCH,
        /** Evidence that points to several properties or towns, or disagrees. */
        AMBIGUOUS_EVIDENCE,
        /** A kept link that newer evidence contradicts. */
        LINK_CONFLICT
    }

    private final Category category;

    ListingMatchReason(Category category) {
        this.category = category;
    }

    /** The coverage group of this reason. */
    public Category category() {
        return category;
    }
}
