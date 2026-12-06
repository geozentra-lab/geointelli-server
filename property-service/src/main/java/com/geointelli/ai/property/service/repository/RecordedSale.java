package com.geointelli.ai.property.service.repository;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One recorded sale as the monthly sale prices read it (SCRUM-220), with the parcel facts the rules need.
 *
 * @param code            trimmed qualification code, null when blank
 * @param description     qualification description, only read for codes that some rule qualifies (else null)
 * @param countyFips      FIPS code of the parcel's county, null without a county
 * @param useCode         property use code of the parcel ({@code properties.dor_code}), as stored
 * @param heatedArea      heated area of the parcel in square feet, or null
 * @param zip             ZIP code of the parcel's address, as stored, or null
 * @param multiParcelDeed whether the same deed (county, date, price, and instrument number or book and page) is
 *                        recorded on another of our parcels
 * @param duplicate       whether an earlier row has the same parcel, date and price
 */
public record RecordedSale(long propertyId, LocalDate saleDate, BigDecimal price, String code, String description,
        Long countyId, String countyFips, String useCode, BigDecimal heatedArea, String zip, boolean multiParcelDeed,
        boolean duplicate) {
}
