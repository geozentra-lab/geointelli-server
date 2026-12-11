package com.geointelli.ai.property.service.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.geointelli.ai.property.service.dto.ListingRecord;
import com.geointelli.ai.property.service.entity.ListingRejectionReason;
import com.geointelli.ai.property.service.entity.ListingStatus;
import com.geointelli.ai.property.service.exception.InvalidListingRecordException;
import com.geointelli.ai.property.service.service.ListingNormalizationService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Applies the field mapping of SCRUM-118 to one raw Realtor.com record (field names as returned by HomeHarvest with
 * {@code return_type="raw"}). Every value is checked: a wrong value rejects the record with its reason instead of
 * being guessed, and a missing value stays null.
 */
@Service
public class ListingNormalizationServiceImpl implements ListingNormalizationService {

    /** Longest source identifier (property_id, listing_id). */
    static final int MAX_IDENTIFIER = 40;
    /** Tags containing one of these words are financing information, which the platform does not store. */
    static final List<String> FINANCING_WORDS = List.of("financ", "mortgage", "foreclos", "loan", "assumable",
            "payment", "interest");

    private static final BigDecimal MAX_PRICE = new BigDecimal("1000000000000");      // numeric(14,2)
    private static final BigDecimal MAX_SMALL_AMOUNT = new BigDecimal("100000000");   // numeric(10,2)

    /*
     * Limits checked before a number is rounded or converted. A value such as "1e300000000" is short to send but
     * takes minutes to round, and "1e999999999" cannot be rounded at all: such a value rejects its record at once.
     */
    /** Longest text read as a number. */
    static final int MAX_NUMBER_TEXT = 40;
    /** Most digits before the decimal point (the widest column, numeric(14,2), has 12). */
    static final int MAX_INTEGER_DIGITS = 18;
    /** Most digits after the decimal point. */
    static final int MAX_DECIMALS = 100;
    /** A whole number sent as a JSON floating-point number is exact only up to 2^53. */
    private static final BigDecimal MAX_EXACT_DOUBLE = BigDecimal.valueOf(1L << 53);
    /** Longest text read as a date or a date and time. */
    static final int MAX_DATE_TEXT = 40;
    /** Dates and times outside these years are not plausible, and some cannot be stored by PostgreSQL. */
    static final int MIN_YEAR = 1800;
    static final int MAX_YEAR = 2200;
    /** Longest part of a wrong value quoted in a rejection detail. */
    private static final int MAX_QUOTED = 60;

    /** {@inheritDoc} */
    @Override
    public ListingRecord normalize(JsonNode raw, Set<String> supportedCounties) {
        if (raw == null || !raw.isObject()) {
            throw reject(ListingRejectionReason.NOT_AN_OBJECT, "the record is not a JSON object");
        }

        // Identity: property_id is required; listing_id is empty when the home was never listed. An identifier sent
        // as a JSON number (2971234567.0, as a pandas float column writes it) is read as its digits, "2971234567"
        String propertyId = identifier(raw.path("property_id"), "property_id", MAX_IDENTIFIER,
                ListingRejectionReason.INVALID_IDENTIFIER);
        if (propertyId == null || propertyId.isEmpty()) {
            throw reject(ListingRejectionReason.MISSING_PROPERTY_ID, "property_id is missing");
        }
        String listingId = identifier(raw.path("listing_id"), "listing_id", MAX_IDENTIFIER,
                ListingRejectionReason.INVALID_IDENTIFIER);

        // Status: rentals are out of scope
        String statusText = text(raw.path("status"), "status", 40, ListingRejectionReason.UNKNOWN_STATUS);
        if (statusText == null) {
            throw reject(ListingRejectionReason.MISSING_STATUS, "status is missing");
        }
        ListingStatus status = ListingStatus.fromProvider(statusText).orElseThrow(() ->
                reject(ListingRejectionReason.UNKNOWN_STATUS, "status is not a known value: " + statusText));
        if (status == ListingStatus.FOR_RENT) {
            throw reject(ListingRejectionReason.RENTAL_OUT_OF_SCOPE, "status is for_rent");
        }

        // Location: a 5-digit county of ours is required (a folio or an address alone is not unique across counties)
        JsonNode address = raw.path("location").path("address");
        JsonNode county = raw.path("location").path("county");
        String countyFips = countyFips(county.path("fips_code"));
        if (!supportedCounties.contains(countyFips)) {
            throw reject(ListingRejectionReason.UNSUPPORTED_COUNTY, "county " + countyFips + " is not supported");
        }
        BigDecimal latitude = coordinate(address.path("coordinate").path("lat"), "location.address.coordinate.lat", 90);
        BigDecimal longitude = coordinate(address.path("coordinate").path("lon"), "location.address.coordinate.lon",
                180);
        if ((latitude == null) != (longitude == null)) {
            throw reject(ListingRejectionReason.INVALID_LOCATION, "only one of lat and lon is given");
        }

        // Prices: asking price and completed sale kept apart; price per sqft only while for sale or pending
        BigDecimal pricePerSqft = money(raw.path("price_per_sqft"), "price_per_sqft", MAX_SMALL_AMOUNT);
        boolean onMarket = status == ListingStatus.FOR_SALE || status == ListingStatus.PENDING;

        JsonNode source = raw.path("source");
        JsonNode tax = raw.path("tax_record");
        JsonNode flags = raw.path("flags");
        JsonNode description = raw.path("description");
        String publicRecordId = identifier(tax.path("public_record_id"), "tax_record.public_record_id", 60,
                ListingRejectionReason.TEXT_TOO_LONG);
        if (publicRecordId == null) {
            publicRecordId = identifier(tax.path("cl_id"), "tax_record.cl_id", 60, ListingRejectionReason.TEXT_TOO_LONG);
        }

        return new ListingRecord(
                propertyId,
                listingId == null ? "" : listingId,
                identifier(source.path("listing_id"), "source.listing_id", 40, ListingRejectionReason.TEXT_TOO_LONG),
                text(source.path("id"), "source.id", 40),
                text(raw.path("permalink"), "permalink", 2000),
                publicRecordId,
                identifier(tax.path("tax_parcel_id"), "tax_record.tax_parcel_id", 60,
                        ListingRejectionReason.TEXT_TOO_LONG),
                status,
                text(raw.path("mls_status"), "mls_status", 40),
                bool(flags.path("is_pending")),
                bool(flags.path("is_contingent")),
                bool(flags.path("is_new_construction")),
                tags(raw.path("tags")),
                money(raw.path("list_price"), "list_price", MAX_PRICE),
                money(raw.path("list_price_min"), "list_price_min", MAX_PRICE),
                money(raw.path("list_price_max"), "list_price_max", MAX_PRICE),
                onMarket ? pricePerSqft : null,
                money(raw.path("hoa").path("fee"), "hoa.fee", MAX_SMALL_AMOUNT),
                money(raw.path("last_sold_price"), "last_sold_price", MAX_PRICE),
                date(raw.path("last_sold_date"), "last_sold_date"),
                instant(raw.path("list_date"), "list_date"),
                instant(raw.path("pending_date"), "pending_date"),
                instant(raw.path("last_status_change_date"), "last_status_change_date"),
                instant(raw.path("last_update_date"), "last_update_date"),
                date(tax.path("last_update_date"), "tax_record.last_update_date"),
                text(address.path("line"), "location.address.line", 2000),
                text(address.path("street_number"), "location.address.street_number", 20),
                text(address.path("street_direction"), "location.address.street_direction", 10),
                text(address.path("street_name"), "location.address.street_name", 2000),
                text(address.path("street_suffix"), "location.address.street_suffix", 20),
                text(address.path("unit"), "location.address.unit", 40),
                text(address.path("city"), "location.address.city", 100),
                stateCode(address.path("state_code")),
                zipCode(address.path("postal_code")),
                latitude,
                longitude,
                text(county.path("name"), "location.county.name", 100),
                countyFips,
                text(raw.path("location").path("neighborhoods").path(0).path("name"),
                        "location.neighborhoods[0].name", 100),
                text(description.path("type"), "description.type", 40),
                count(description.path("beds"), "description.beds"),
                count(description.path("baths_full"), "description.baths_full"),
                count(description.path("baths_half"), "description.baths_half"),
                count(description.path("sqft"), "description.sqft"),
                count(description.path("lot_sqft"), "description.lot_sqft"),
                count(description.path("year_built"), "description.year_built"),
                count(description.path("stories"), "description.stories"),
                count(description.path("garage"), "description.garage"));
    }

    /** True when the value is absent, JSON null or blank text. */
    private static boolean missing(JsonNode node) {
        return node.isMissingNode() || node.isNull() || (node.isTextual() && node.asText().isBlank());
    }

    private static String text(JsonNode node, String field, int maxLength) {
        return text(node, field, maxLength, ListingRejectionReason.TEXT_TOO_LONG);
    }

    /**
     * Trimmed text; null when missing; rejected with the given reason when too long or not a plain value, and as
     * INVALID_TEXT when it holds a NUL character, which PostgreSQL text cannot store.
     */
    private static String text(JsonNode node, String field, int maxLength, ListingRejectionReason tooLong) {
        if (missing(node)) {
            return null;
        }
        if (!node.isValueNode()) {
            throw reject(tooLong, field + " is not a text value");
        }
        String value = node.asText().trim();
        if (value.length() > maxLength) {
            throw reject(tooLong, field + " is longer than " + maxLength + " characters");
        }
        if (value.indexOf('\0') >= 0) {
            throw reject(ListingRejectionReason.INVALID_TEXT, field + " contains a NUL character");
        }
        return value;
    }

    /**
     * A source identifier: text as given, or a JSON number written as its digits (2971234567.0 and 2971234567 both
     * give "2971234567", like the text "2971234567"). A number that is not whole, or a floating-point number above
     * 2^53 (no longer exact once read), is rejected as INVALID_IDENTIFIER; a text identifier is never rewritten.
     */
    private static String identifier(JsonNode node, String field, int maxLength, ListingRejectionReason tooLong) {
        if (missing(node) || !node.isNumber()) {
            return text(node, field, maxLength, tooLong);
        }
        BigDecimal value;
        try {
            value = node.decimalValue();
        } catch (NumberFormatException e) {
            throw reject(ListingRejectionReason.INVALID_IDENTIFIER, field + " is not a finite number: " + quote(node));
        }
        if (value.precision() - value.scale() > maxLength || value.scale() > MAX_DECIMALS) {
            throw reject(tooLong, field + " is longer than " + maxLength + " characters");
        }
        if (node.isFloatingPointNumber() && value.abs().compareTo(MAX_EXACT_DOUBLE) > 0) {
            throw reject(ListingRejectionReason.INVALID_IDENTIFIER, field + " is too large to be read exactly as a "
                    + "number; send it as text: " + quote(node));
        }
        try {
            return value.stripTrailingZeros().toBigIntegerExact().toString();
        } catch (ArithmeticException e) {
            throw reject(ListingRejectionReason.INVALID_IDENTIFIER, field + " is not a whole number: " + quote(node));
        }
    }

    /** Amount in USD with two decimals; null when missing; rejected when not a number, negative or too large. */
    private static BigDecimal money(JsonNode node, String field, BigDecimal limit) {
        if (missing(node)) {
            return null;
        }
        BigDecimal value = number(node, field, ListingRejectionReason.INVALID_PRICE);
        if (value.signum() < 0) {
            throw reject(ListingRejectionReason.INVALID_PRICE, field + " is negative: " + quote(node));
        }
        BigDecimal amount = value.setScale(2, RoundingMode.HALF_UP);
        if (amount.compareTo(limit) >= 0) {
            throw reject(ListingRejectionReason.INVALID_PRICE, field + " is too large: " + quote(node));
        }
        return amount;
    }

    /** Whole number 0 or more (beds, square feet, year...); null when missing. 3.0 is read as 3, 2.5 is rejected. */
    private static Integer count(JsonNode node, String field) {
        if (missing(node)) {
            return null;
        }
        BigDecimal value = number(node, field, ListingRejectionReason.INVALID_NUMBER);
        try {
            int whole = value.intValueExact();
            if (whole < 0) {
                throw reject(ListingRejectionReason.INVALID_NUMBER, field + " is negative: " + quote(node));
            }
            return whole;
        } catch (ArithmeticException e) {
            throw reject(ListingRejectionReason.INVALID_NUMBER, field + " is not a whole number: " + quote(node));
        }
    }

    /**
     * A JSON number, or a text holding one, checked before any rounding or conversion: rejected with the given reason
     * when it is not finite (1e999 is read by JSON as infinity), when the text is over {@value #MAX_NUMBER_TEXT}
     * characters, or when it has more than {@value #MAX_INTEGER_DIGITS} digits before the decimal point or
     * {@value #MAX_DECIMALS} after it ("1e300000000", "1e-999999999"). Each of these checks is instant.
     */
    private static BigDecimal number(JsonNode node, String field, ListingRejectionReason reason) {
        BigDecimal value = null;
        if (node.isNumber()) {
            try {
                value = node.decimalValue();
            } catch (NumberFormatException e) {
                throw reject(reason, field + " is not a finite number: " + quote(node));
            }
        } else if (node.isTextual() && node.asText().trim().length() <= MAX_NUMBER_TEXT) {
            try {
                value = new BigDecimal(node.asText().trim());
            } catch (NumberFormatException e) {
                // rejected below
            }
        }
        if (value == null) {
            throw reject(reason, field + " is not a number: " + quote(node));
        }
        if (value.signum() == 0) {
            return BigDecimal.ZERO;
        }
        if (value.precision() - value.scale() > MAX_INTEGER_DIGITS || value.scale() > MAX_DECIMALS) {
            throw reject(reason, field + " is not a plausible number: " + quote(node));
        }
        return value;
    }

    /** Latitude or longitude with six decimals; rejected when out of range. */
    private static BigDecimal coordinate(JsonNode node, String field, int range) {
        if (missing(node)) {
            return null;
        }
        BigDecimal value = number(node, field, ListingRejectionReason.INVALID_LOCATION);
        if (value.abs().compareTo(BigDecimal.valueOf(range)) > 0) {
            throw reject(ListingRejectionReason.INVALID_LOCATION, field + " is out of range: " + quote(node));
        }
        return value.setScale(6, RoundingMode.HALF_UP);
    }

    /** true, false or null (unknown); null is never read as false. */
    private static Boolean bool(JsonNode node) {
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isTextual() && ("true".equalsIgnoreCase(node.asText()) || "false".equalsIgnoreCase(node.asText()))) {
            return Boolean.valueOf(node.asText());
        }
        return null;
    }

    /** Provider tags without the financing ones and without repeats; null when none is left. */
    private static List<String> tags(JsonNode node) {
        if (!node.isArray()) {
            return null;
        }
        List<String> tags = new ArrayList<>();
        for (JsonNode tag : node) {
            if (!tag.isTextual() || tag.asText().isBlank()) {
                continue;
            }
            String value = tag.asText().trim();
            if (value.indexOf('\0') >= 0) {
                throw reject(ListingRejectionReason.INVALID_TEXT, "tags contains a NUL character");
            }
            String lower = value.toLowerCase(Locale.ROOT);
            if (FINANCING_WORDS.stream().noneMatch(lower::contains) && !tags.contains(value)) {
                tags.add(value);
            }
        }
        return tags.isEmpty() ? null : List.copyOf(tags);
    }

    /**
     * A date and time in UTC. Accepts 2026-10-05T14:00:00Z, with an offset or fractions of a second, without a zone
     * (read as UTC), with a space instead of T, or a date alone (midnight UTC). Rejected outside the years
     * {@value #MIN_YEAR} to {@value #MAX_YEAR}.
     */
    private static Instant instant(JsonNode node, String field) {
        if (missing(node)) {
            return null;
        }
        String value = node.asText().trim().replace(' ', 'T');
        Instant instant = value.length() > MAX_DATE_TEXT ? null : parseInstant(value);
        if (instant == null) {
            throw reject(ListingRejectionReason.INVALID_DATE, field + " is not a date: " + quote(node));
        }
        checkYear(instant.atOffset(ZoneOffset.UTC).getYear(), node, field);
        return instant;
    }

    /** The instant written in one of the accepted formats; null when none fits. */
    private static Instant parseInstant(String value) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            // try the next format
        }
        try {
            return LocalDateTime.parse(value).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            // try the next format
        }
        try {
            return LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * A calendar date: 2019-06-12, or the date part of 2019-06-12T00:00:00Z. Rejected outside the years
     * {@value #MIN_YEAR} to {@value #MAX_YEAR}.
     */
    private static LocalDate date(JsonNode node, String field) {
        if (missing(node)) {
            return null;
        }
        String value = node.asText().trim();
        LocalDate date;
        try {
            date = LocalDate.parse(value.length() > 10 ? value.substring(0, 10) : value);
        } catch (DateTimeParseException e) {
            throw reject(ListingRejectionReason.INVALID_DATE, field + " is not a date: " + quote(node));
        }
        checkYear(date.getYear(), node, field);
        return date;
    }

    private static void checkYear(int year, JsonNode node, String field) {
        if (year < MIN_YEAR || year > MAX_YEAR) {
            throw reject(ListingRejectionReason.INVALID_DATE, field + " is outside the years " + MIN_YEAR + " to "
                    + MAX_YEAR + ": " + quote(node));
        }
    }

    /** 5-digit county FIPS code, required. A number such as 4013 (Arizona, Maricopa) is read as 04013. */
    private static String countyFips(JsonNode node) {
        if (missing(node)) {
            throw reject(ListingRejectionReason.INVALID_LOCATION, "location.county.fips_code is missing");
        }
        String value = node.asText().trim();
        if (value.matches("\\d{4}")) {
            value = "0" + value;
        }
        if (!value.matches("\\d{5}")) {
            throw reject(ListingRejectionReason.INVALID_LOCATION,
                    "location.county.fips_code is not 5 digits: " + quote(node));
        }
        return value;
    }

    /** 5-digit ZIP code; a ZIP+4 such as 33136-1234 keeps its first 5 digits; null when missing. */
    private static String zipCode(JsonNode node) {
        if (missing(node)) {
            return null;
        }
        String value = node.asText().trim();
        if (!value.matches("\\d{5}(-\\d{4})?")) {
            throw reject(ListingRejectionReason.INVALID_LOCATION,
                    "location.address.postal_code is not a ZIP code: " + quote(node));
        }
        return value.substring(0, 5);
    }

    /** Two-letter state code in upper case; null when missing. */
    private static String stateCode(JsonNode node) {
        if (missing(node)) {
            return null;
        }
        String value = node.asText().trim().toUpperCase(Locale.ROOT);
        if (!value.matches("[A-Z]{2}")) {
            throw reject(ListingRejectionReason.INVALID_LOCATION,
                    "location.address.state_code is not 2 letters: " + quote(node));
        }
        return value;
    }

    /** The value as written, cut to {@value #MAX_QUOTED} characters, for a rejection detail. */
    private static String quote(JsonNode node) {
        String text = node.isValueNode() ? node.asText() : node.toString();
        return text.length() > MAX_QUOTED ? text.substring(0, MAX_QUOTED) + "..." : text;
    }

    private static InvalidListingRecordException reject(ListingRejectionReason reason, String detail) {
        return new InvalidListingRecordException(reason, detail);
    }
}
