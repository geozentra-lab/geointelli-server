package com.geointelli.ai.property.service.dto;

import java.math.BigDecimal;
import java.util.List;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class PropertySearchRequest {
    @Positive
    private Long countyId;
    @Size(max = 100)
    private String state;
    @Size(max = 255)
    private String city;
    @Size(max = 20)
    private String zip;
    @Size(max = 255)
    private String address;
    @Size(max = 255)
    private String neighborhood;
    /**
     * SCRUM-219: a place picked in the map search, with {@code placeId}: STATE, COUNTY, CITY, ZIP or NEIGHBORHOOD.
     * A state or county keeps the properties of its counties; any other place the properties whose parcel's interior
     * point lies in its outline.
     */
    @Size(max = 20)
    private String placeType;
    /** SCRUM-219: id of the place as the map search returns it (state code, county FIPS, GEOID, ZIP or id). */
    @Size(max = 20)
    private String placeId;
    @Size(max = 255)
    private String propertyType;
    @Size(max = 255)
    private String dorCode;
    @DecimalMin("0")
    private BigDecimal minBedrooms;
    @DecimalMin("0")
    private BigDecimal maxBedrooms;
    @DecimalMin("0")
    private BigDecimal minBathrooms;
    @DecimalMin("0")
    private BigDecimal maxBathrooms;
    @DecimalMin("0")
    private BigDecimal minLivingAreaSqft;
    @DecimalMin("0")
    private BigDecimal maxLivingAreaSqft;
    @Min(1) @Max(9999)
    private Integer minYearBuilt;
    @Min(1) @Max(9999)
    private Integer maxYearBuilt;
    @DecimalMin("0")
    private BigDecimal minLotSize;
    @DecimalMin("0")
    private BigDecimal maxLotSize;
    /**
     * SCRUM-246: lowest shown ZentraValue, in USD. Only properties whose stored estimate is supported or limited
     * (the ones the valuation page shows) can match a price filter.
     */
    @Schema(description = "Lowest shown ZentraValue in USD (SCRUM-246). Only properties with a supported or limited "
        + "estimate match a price filter.", example = "300000")
    @DecimalMin("0")
    private BigDecimal minPrice;
    /** SCRUM-246: highest shown ZentraValue, in USD; see {@link #minPrice}. */
    @Schema(description = "Highest shown ZentraValue in USD (SCRUM-246). Only properties with a supported or limited "
        + "estimate match a price filter.", example = "500000")
    @DecimalMin("0")
    private BigDecimal maxPrice;
    /**
     * Lowest asking price of the property's current listing, in USD. The current listing is the most recent
     * listing of an authorized source linked to the property (as {@code GET /api/properties/id/{id}/listings} shows
     * it); a property without one, or whose current listing has no asking price, never matches.
     */
    @Schema(description = "Lowest asking price of the current listing in USD. Properties without a "
        + "current listing or without an asking price never match.", example = "300000")
    @DecimalMin("0")
    private BigDecimal minListPrice;
    /** Highest asking price of the current listing, in USD; see {@link #minListPrice}. */
    @Schema(description = "Highest asking price of the current listing in USD.", example = "500000")
    @DecimalMin("0")
    private BigDecimal maxListPrice;
    /**
     * Statuses of the current listing to keep, any of FOR_SALE, PENDING, SOLD, OFF_MARKET and OTHER, in any
     * letter case; {@code listingStatus=FOR_SALE,PENDING} keeps both. A property without a current listing never
     * matches.
     */
    @Schema(description = "Statuses of the current listing: FOR_SALE, PENDING, SOLD, OFF_MARKET or OTHER, "
        + "comma-separated.", example = "FOR_SALE,PENDING")
    @Size(max = 5)
    private List<String> listingStatus;
    /**
     * When true, keeps the properties whose current listing asks less than its first known asking price
     * (the first observation of the same listing with a price). False or absent: no filter.
     */
    @Schema(description = "true: only properties whose current listing asks less than its first known asking "
        + "price. false or absent: no filter.", example = "true")
    private Boolean priceReduced;
    /*
     * Amenities, read from the extra features the county publishes (Amenity, amenity index of V78). true: the county
     * lists the amenity for the property. false: the county publishes the amenity but not for this property;
     * properties of a county that does not publish it are unknown and left out. Absent: no filter.
     */
    /** Swimming pool (Amenity.POOL). */
    @Schema(description = "true: a pool is listed for the property by the county. false: the county publishes pools "
        + "but lists none for the property (unknown properties are left out). Absent: no filter.", example = "true")
    private Boolean hasPool;
    /** Spa, hot tub or jacuzzi (Amenity.SPA). */
    @Schema(description = "Spa, hot tub or jacuzzi; true, false or absent as for hasPool.", example = "true")
    private Boolean hasSpa;
    /** Garage, attached or detached (Amenity.GARAGE). */
    @Schema(description = "Garage, attached or detached; true, false or absent as for hasPool.", example = "true")
    private Boolean hasGarage;
    /** Fireplace (Amenity.FIREPLACE). */
    @Schema(description = "Fireplace; true, false or absent as for hasPool.", example = "true")
    private Boolean hasFireplace;
    /** Boat dock, lift, slip or house (Amenity.DOCK). */
    @Schema(description = "Boat dock, lift, slip or house; true, false or absent as for hasPool.", example = "true")
    private Boolean hasDock;
    @DecimalMin("-180") @DecimalMax("180")
    private BigDecimal minLon;
    @DecimalMin("-90") @DecimalMax("90")
    private BigDecimal minLat;
    @DecimalMin("-180") @DecimalMax("180")
    private BigDecimal maxLon;
    @DecimalMin("-90") @DecimalMax("90")
    private BigDecimal maxLat;
    @Min(0)
    private int page = 0;
    @Min(1) @Max(100)
    private int size = 20;
    private String sortBy = "id";
    private String direction = "asc";
}
