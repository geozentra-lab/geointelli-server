package com.geointelli.ai.property.service.enums;

import lombok.Getter;

/**
 * Why a recorded sale is left out of the monthly sale prices (SCRUM-220). A sale is counted under the first rule,
 * in this order, that excludes it, so the counts of one run add up to the sales read minus the qualified ones.
 */
@Getter
public enum RecordedSaleExclusion {
    DUPLICATE_RECORD("Another sale row of the same parcel, date and price (the sale is counted once)"),
    INVALID_DATE("Sale date before 1900 or after the run date"),
    COUNTY_NOT_COVERED("The parcel has no county, or a county whose codes are not mapped (Florida counties and "
            + "Maricopa are)"),
    BLANK_CODE("No qualification code"),
    UNMAPPED_CODE("A qualification code with no rule in market/sale-qualification-codes.csv"),
    EXCLUDED_CODE("The qualification code or its description excludes the sale (not arm's length, or not usable)"),
    MULTI_PARCEL_CODE("The qualification code or its description marks a deed of several parcels"),
    MULTI_PARCEL_DEED("One deed recorded on several of our parcels (same county, date, price, and instrument number "
            + "or book and page)"),
    PRICE_BELOW_FLOOR("No price, or a price below the floor"),
    NOT_RESIDENTIAL("Not a residential property type, or no property use code");

    private final String description;

    RecordedSaleExclusion(String description) {
        this.description = description;
    }
}
