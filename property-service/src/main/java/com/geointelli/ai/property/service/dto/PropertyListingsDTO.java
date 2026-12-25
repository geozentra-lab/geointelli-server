package com.geointelli.ai.property.service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.geointelli.ai.property.service.entity.ListingStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The listing of one property (SCRUM-121, story SCRUM-51), read from the stored listings (SCRUM-119) linked to the
 * property by the matching of SCRUM-120. No provider is contacted. A value the source does not give is null, never 0.
 *
 * @param propertyId property ID
 * @param status     {@link Status#LISTED} when the property has a linked listing, {@link Status#NO_LISTING} otherwise
 * @param current    the most recent linked listing; null when {@code status} is {@link Status#NO_LISTING}
 * @param history    one page of the asking-price and status history of the property's listings (SCRUM-122), newest
 *                   first; empty when {@code status} is {@link Status#NO_LISTING}
 */
public record PropertyListingsDTO(Long propertyId, Status status, CurrentListing current,
                                  PageResponse<HistoryEntry> history) {

    /** Whether the property has a listing. An unknown property is a 404, never one of these. */
    public enum Status {
        /** At least one listing of an authorized source is linked to the property; {@code current} is the latest. */
        LISTED,
        /**
         * The property exists but no listing of an authorized source is linked to it. A linked record of a home that
         * was never listed at the source is not a listing, so it gives this status too.
         */
        NO_LISTING
    }

    /**
     * Builds the response of a property without a listing.
     *
     * @param propertyId property ID
     * @param history    the history page, with no entries
     * @return the response with status {@link Status#NO_LISTING}
     */
    public static PropertyListingsDTO noListing(Long propertyId, PageResponse<HistoryEntry> history) {
        return new PropertyListingsDTO(propertyId, Status.NO_LISTING, null, history);
    }

    /**
     * Builds the response of a property with a listing.
     *
     * @param propertyId property ID
     * @param current    the most recent linked listing
     * @param history    one page of the property's listing history
     * @return the response with status {@link Status#LISTED}
     */
    public static PropertyListingsDTO listed(Long propertyId, CurrentListing current,
                                             PageResponse<HistoryEntry> history) {
        return new PropertyListingsDTO(propertyId, Status.LISTED, current, history);
    }

    /**
     * The most recent listing of the property, as the source last gave it. A record of a home that was never listed
     * at the source is not a listing and is never returned here.
     *
     * @param listingId       stored listing ID
     * @param listingStatus   status at the source: FOR_SALE, PENDING, SOLD, OFF_MARKET or OTHER, the values the
     *                        listings table allows ({@link ListingStatus#FOR_RENT} is never stored)
     * @param askingPrice     price asked by the seller, USD; never the completed-sale price
     * @param hoaFeeMonthly   monthly homeowners association fee, USD
     * @param listedAt        when the home was listed
     * @param statusChangedAt when the status last changed at the source
     * @param source          where the listing comes from
     * @param freshness       how recent the listing is
     */
    public record CurrentListing(
            Long listingId,
            // documented as a string: on an enum, allowableValues would be added to every constant, FOR_RENT included
            @Schema(description = "Status at the source", example = "FOR_SALE", implementation = String.class,
                    allowableValues = { "FOR_SALE", "PENDING", "SOLD", "OFF_MARKET", "OTHER" })
            ListingStatus listingStatus,
            BigDecimal askingPrice,
            BigDecimal hoaFeeMonthly,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant listedAt,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant statusChangedAt,
            Source source,
            Freshness freshness) {
    }

    /**
     * The listing source.
     *
     * @param code source code, for example {@code REALTOR_COM}
     * @param name source name, for example {@code Realtor.com listing search}
     * @param url  absolute URL of the listing page at the source. Realtor.com gives only the page's path
     *             ({@code permalink}), so the URL is {@code https://www.realtor.com/realestateandhomes-detail/}
     *             followed by it; a permalink already stored as an absolute {@code http(s)} URL is returned as it is.
     *             Null when the source gives no permalink, or for a source other than Realtor.com
     */
    public record Source(
            @Schema(description = "Source code", example = "REALTOR_COM") String code,
            @Schema(description = "Source name", example = "Realtor.com listing search") String name,
            @Schema(description = "Absolute URL of the listing page at the source. For Realtor.com: "
                    + "https://www.realtor.com/realestateandhomes-detail/ followed by the permalink the source gives; "
                    + "a permalink that is already an absolute http(s) URL is returned as it is. Null when the source "
                    + "gives no permalink, or for a source other than Realtor.com.",
                    example = "https://www.realtor.com/realestateandhomes-detail/"
                            + "123-Example-St_Miami_FL_33131_M00000-00000")
            String url) {
    }

    /**
     * How recent the listing is.
     *
     * @param sourceUpdatedAt when the record last changed at the source
     * @param lastSeenAt      when an import last found the listing at the source
     */
    public record Freshness(
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant sourceUpdatedAt,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant lastSeenAt) {
    }

    /** What an entry of the history records. */
    public enum Change {
        /**
         * The first observation of the listing: when it was first imported, or, for a listing stored before the
         * history existed (migration V72), its values at that time. Not necessarily the original asking price.
         */
        FIRST_SEEN,
        /** The asking price changed; the status stayed the same. */
        PRICE_CHANGE,
        /** The status changed (for example FOR_SALE to SOLD); the asking price stayed the same. */
        STATUS_CHANGE,
        /** Both the asking price and the status changed in the same import. */
        PRICE_AND_STATUS_CHANGE
    }

    /**
     * One observed change of a listing linked to the property: its status and asking price after the change. Only
     * asking prices are recorded, never a completed-sale price.
     *
     * @param listingId           stored listing ID; a relisting of the home is another listing
     * @param change              what changed compared with the previous entry of the same listing
     * @param listingStatus       status at the source after the change
     * @param askingPrice         price asked by the seller after the change, USD; null when the source never gave one
     * @param previousAskingPrice asking price of the previous entry of the same listing; null for {@code FIRST_SEEN}
     * @param changedAt           when the record changed at the source (source last update date); null when the
     *                            source gives no date
     * @param observedAt          when the import that observed the change collected its file; always known
     * @param source              where the listing comes from
     */
    public record HistoryEntry(
            Long listingId,
            @Schema(example = "PRICE_CHANGE") Change change,
            @Schema(description = "Status at the source after the change", example = "FOR_SALE",
                    implementation = String.class,
                    allowableValues = { "FOR_SALE", "PENDING", "SOLD", "OFF_MARKET", "OTHER" })
            ListingStatus listingStatus,
            @Schema(description = "Asking price after the change, USD; never a sale price", example = "520000.00")
            BigDecimal askingPrice,
            @Schema(description = "Asking price before the change, USD; null for FIRST_SEEN", example = "550000.00")
            BigDecimal previousAskingPrice,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant changedAt,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant observedAt,
            Source source) {
    }
}
