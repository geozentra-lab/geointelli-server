package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.geointelli.ai.property.service.dto.ListingRecord;
import com.geointelli.ai.property.service.entity.ListingRejectionReason;
import com.geointelli.ai.property.service.entity.ListingStatus;
import com.geointelli.ai.property.service.exception.InvalidListingRecordException;

/** The SCRUM-118 field mapping applied to one raw Realtor.com record (SCRUM-119). No database. */
class ListingNormalizationServiceImplTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> COUNTIES = Set.of("12086", "12011", "04013");

    private final ListingNormalizationServiceImpl service = new ListingNormalizationServiceImpl();

    /** A for-sale home in Miami-Dade, with fields that must not be kept. */
    private static ObjectNode home() throws Exception {
        return (ObjectNode) JSON.readTree("""
                {"property_id":"9876543210","listing_id":"2971234567","status":"for_sale","mls_status":"Active",
                 "list_price":450000,"price_per_sqft":250,"list_date":"2026-10-05T14:00:00Z",
                 "last_update_date":"2026-11-18T09:30:00Z","last_sold_price":310000,"last_sold_date":"2019-06-12",
                 "flags":{"is_pending":false,"is_contingent":null},
                 "tags":["swimming_pool","assumable_loan","swimming_pool","FHA_financing"],
                 "hoa":{"fee":0},"source":{"listing_id":"A11223344","id":"MFRMLS"},
                 "tax_record":{"cl_id":"CL-1","last_update_date":"2026-01-02T00:00:00Z"},
                 "location":{"address":{"line":"1234 NW 5th Ave","city":"Miami","state_code":"fl",
                   "postal_code":"33136-1234","coordinate":{"lat":25.79,"lon":-80.2}},
                   "county":{"name":"Miami-Dade","fips_code":"12086"}},
                 "description":{"type":"single_family","beds":3,"baths_full":2,"baths_half":null,"sqft":1800,
                   "garage":2.0,"text":"Beautiful home"},
                 "photos":["https://example.invalid/1.jpg"],"advertisers":[{"name":"Agent"}]}
                """);
    }

    private ListingRejectionReason rejected(ObjectNode raw) {
        return assertThrows(InvalidListingRecordException.class, () -> service.normalize(raw, COUNTIES)).getReason();
    }

    @Test
    @DisplayName("When a for-sale home is normalized, then list price is the asking price and the last sale stays apart")
    void whenForSale_thenAskingAndSalePricesApart() throws Exception {
        ListingRecord l = service.normalize(home(), COUNTIES);

        assertEquals("9876543210", l.sourcePropertyId());
        assertEquals("2971234567", l.sourceListingId());
        assertEquals("A11223344", l.mlsNumber());
        assertEquals("MFRMLS", l.mlsSet());
        assertEquals(ListingStatus.FOR_SALE, l.listingStatus());
        assertEquals(new BigDecimal("450000.00"), l.askingPrice());
        assertEquals(new BigDecimal("250.00"), l.askingPricePerSqft());
        assertEquals(new BigDecimal("310000.00"), l.lastSoldPrice());
        assertEquals(LocalDate.of(2019, 6, 12), l.lastSoldAt());
        assertEquals(Instant.parse("2026-10-05T14:00:00Z"), l.listedAt());
        assertEquals(Instant.parse("2026-11-18T09:30:00Z"), l.sourceUpdatedAt());
        assertEquals(LocalDate.of(2026, 1, 2), l.taxRecordUpdatedAt());
        assertEquals("CL-1", l.sourcePublicRecordId());
        assertEquals(new BigDecimal("0.00"), l.hoaFeeMonthly());
    }

    @Test
    @DisplayName("When values are missing, then they stay null, never 0 or false")
    void whenMissing_thenNull() throws Exception {
        ListingRecord l = service.normalize(home(), COUNTIES);

        assertNull(l.bathroomsHalf());
        assertNull(l.lotSqft());
        assertNull(l.flagContingent());
        assertNull(l.flagNewConstruction());
        assertNull(l.askingPriceMin());
        assertNull(l.pendingAt());
        assertEquals(Boolean.FALSE, l.flagPending());
    }

    @Test
    @DisplayName("When the location is read, then ZIP+4 keeps 5 digits, state is upper case, Arizona FIPS gets its 0")
    void whenLocation_thenNormalized() throws Exception {
        ListingRecord l = service.normalize(home(), COUNTIES);
        assertEquals("33136", l.zipCode());
        assertEquals("FL", l.stateCode());
        assertEquals("12086", l.countyFips());
        assertEquals(new BigDecimal("25.790000"), l.latitude());
        assertEquals(2, l.garageSpaces());

        ObjectNode arizona = home();
        ((ObjectNode) arizona.path("location").path("county")).put("fips_code", 4013);
        assertEquals("04013", service.normalize(arizona, COUNTIES).countyFips());
    }

    @Test
    @DisplayName("When tags mention financing or repeat, then they are dropped")
    void whenTags_thenFinancingDropped() throws Exception {
        assertEquals(List.of("swimming_pool"), service.normalize(home(), COUNTIES).tags());

        ObjectNode onlyFinancing = home();
        onlyFinancing.putArray("tags").add("assumable_loan");
        assertNull(service.normalize(onlyFinancing, COUNTIES).tags());
    }

    @Test
    @DisplayName("When a home is sold, then the price per sqft is not kept (it comes from the sale price)")
    void whenSold_thenNoPricePerSqft() throws Exception {
        ObjectNode sold = home();
        sold.put("status", "SOLD");
        ListingRecord l = service.normalize(sold, COUNTIES);

        assertEquals(ListingStatus.SOLD, l.listingStatus());
        assertNull(l.askingPricePerSqft());
    }

    @Test
    @DisplayName("When the home was never listed, then the listing id is the empty string")
    void whenNeverListed_thenEmptyListingId() throws Exception {
        ObjectNode never = home();
        never.putNull("listing_id");
        never.put("status", "off_market");
        assertEquals("", service.normalize(never, COUNTIES).sourceListingId());
    }

    @Test
    @DisplayName("When dates come in other formats, then they are read in UTC")
    void whenDateFormats_thenUtc() throws Exception {
        ObjectNode raw = home();
        raw.put("list_date", "2026-10-05 14:00:00");
        raw.put("pending_date", "2026-10-20");
        raw.put("last_status_change_date", "2026-10-21T10:00:00.123456+02:00");
        ListingRecord l = service.normalize(raw, COUNTIES);

        assertEquals(Instant.parse("2026-10-05T14:00:00Z"), l.listedAt());
        assertEquals(Instant.parse("2026-10-20T00:00:00Z"), l.pendingAt());
        assertEquals(Instant.parse("2026-10-21T08:00:00.123456Z"), l.statusChangedAt());
    }

    @Test
    @DisplayName("When the identity or status is wrong, then the record is rejected with its reason")
    void whenIdentityOrStatusWrong_thenRejected() throws Exception {
        assertEquals(ListingRejectionReason.NOT_AN_OBJECT,
                assertThrows(InvalidListingRecordException.class,
                        () -> service.normalize(JSON.readTree("\"abc\""), COUNTIES)).getReason());

        ObjectNode noId = home();
        noId.remove("property_id");
        assertEquals(ListingRejectionReason.MISSING_PROPERTY_ID, rejected(noId));

        ObjectNode longId = home();
        longId.put("listing_id", "1".repeat(41));
        assertEquals(ListingRejectionReason.INVALID_IDENTIFIER, rejected(longId));

        ObjectNode noStatus = home();
        noStatus.remove("status");
        assertEquals(ListingRejectionReason.MISSING_STATUS, rejected(noStatus));

        ObjectNode auction = home();
        auction.put("status", "auction");
        assertEquals(ListingRejectionReason.UNKNOWN_STATUS, rejected(auction));

        ObjectNode rent = home();
        rent.put("status", "for_rent");
        assertEquals(ListingRejectionReason.RENTAL_OUT_OF_SCOPE, rejected(rent));
    }

    @Test
    @DisplayName("When a value is invalid, then the record is rejected with its reason, never guessed")
    void whenValueInvalid_thenRejected() throws Exception {
        ObjectNode negative = home();
        negative.put("list_price", -5);
        assertEquals(ListingRejectionReason.INVALID_PRICE, rejected(negative));

        ObjectNode text = home();
        text.put("last_sold_price", "abc");
        assertEquals(ListingRejectionReason.INVALID_PRICE, rejected(text));

        ObjectNode date = home();
        date.put("list_date", "yesterday");
        assertEquals(ListingRejectionReason.INVALID_DATE, rejected(date));

        ObjectNode beds = home();
        ((ObjectNode) beds.path("description")).put("beds", 2.5);
        assertEquals(ListingRejectionReason.INVALID_NUMBER, rejected(beds));

        ObjectNode mls = home();
        ((ObjectNode) mls.path("source")).put("listing_id", "A".repeat(41));
        assertEquals(ListingRejectionReason.TEXT_TOO_LONG, rejected(mls));
    }

    @Test
    @DisplayName("When the location is invalid or outside our counties, then the record is rejected")
    void whenLocationInvalid_thenRejected() throws Exception {
        ObjectNode noCounty = home();
        ((ObjectNode) noCounty.path("location")).remove("county");
        assertEquals(ListingRejectionReason.INVALID_LOCATION, rejected(noCounty));

        ObjectNode zip = home();
        ((ObjectNode) zip.path("location").path("address")).put("postal_code", "3313");
        assertEquals(ListingRejectionReason.INVALID_LOCATION, rejected(zip));

        ObjectNode latitude = home();
        ((ObjectNode) latitude.path("location").path("address").path("coordinate")).put("lat", 95);
        assertEquals(ListingRejectionReason.INVALID_LOCATION, rejected(latitude));

        ObjectNode oneCoordinate = home();
        ((ObjectNode) oneCoordinate.path("location").path("address").path("coordinate")).remove("lon");
        assertEquals(ListingRejectionReason.INVALID_LOCATION, rejected(oneCoordinate));

        ObjectNode georgia = home();
        ((ObjectNode) georgia.path("location").path("county")).put("fips_code", "13121");
        assertEquals(ListingRejectionReason.UNSUPPORTED_COUNTY, rejected(georgia));
    }
}
