package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.enums.RecordedSaleExclusion;
import com.geointelli.ai.property.service.repository.RecordedSale;
import com.geointelli.ai.property.service.repository.RecordedSaleMonth;

/** The cleaning rules and the monthly grouping of SCRUM-220, without a database. */
class RecordedSaleRulesTest {

    private static final SaleQualificationMapping MAPPING = SaleQualificationMapping.load();
    private static final LocalDate RUN = LocalDate.of(2026, 12, 6);
    private static final BigDecimal FLOOR = RecordedSaleRules.DEFAULT_PRICE_FLOOR;

    /** A qualified Miami-Dade single-family sale in ZIP 33139 that each test changes in one way. */
    private static RecordedSale sale(String code, String price) {
        return new RecordedSale(1L, LocalDate.of(2025, 10, 15), new BigDecimal(price), code, null, 10L, "12086",
                "0101", new BigDecimal("1500"), "33139-1234", false, false);
    }

    private static RecordedSaleExclusion exclusion(RecordedSale sale) {
        return RecordedSaleRules.exclusion(sale, MAPPING, RUN, FLOOR);
    }

    private static RecordedSale with(RecordedSale s, LocalDate date, String fips, String useCode, boolean multi,
            boolean duplicate) {
        return new RecordedSale(s.propertyId(), date, s.price(), s.code(), s.description(), s.countyId(), fips,
                useCode, s.heatedArea(), s.zip(), multi, duplicate);
    }

    @Test
    @DisplayName("Each rule excludes its sales, in the documented order")
    void exclusionsInOrder() {
        RecordedSale ok = sale("Q", "500000");
        assertNull(exclusion(ok));
        assertEquals(RecordedSaleExclusion.DUPLICATE_RECORD, exclusion(with(sale(null, "1"), ok.saleDate(), null,
                null, true, true)), "a repeated row is counted once, whatever else is wrong with it");
        assertEquals(RecordedSaleExclusion.INVALID_DATE, exclusion(with(ok, LocalDate.of(1899, 12, 31), "12086",
                "0101", false, false)));
        assertEquals(RecordedSaleExclusion.INVALID_DATE, exclusion(with(ok, RUN.plusDays(1), "12086", "0101",
                false, false)));
        assertNull(exclusion(with(ok, RUN, "12086", "0101", false, false)), "a sale of the run date counts");
        assertEquals(RecordedSaleExclusion.COUNTY_NOT_COVERED, exclusion(with(ok, ok.saleDate(), null, "0101",
                false, false)));
        assertEquals(RecordedSaleExclusion.COUNTY_NOT_COVERED, exclusion(with(ok, ok.saleDate(), "13121", "0101",
                false, false)));
        assertEquals(RecordedSaleExclusion.BLANK_CODE, exclusion(sale(null, "500000")));
        assertEquals(RecordedSaleExclusion.BLANK_CODE, exclusion(sale("  ", "500000")));
        assertEquals(RecordedSaleExclusion.UNMAPPED_CODE, exclusion(sale("ZZ", "500000")));
        assertEquals(RecordedSaleExclusion.EXCLUDED_CODE, exclusion(sale("U", "500000")));
        assertEquals(RecordedSaleExclusion.MULTI_PARCEL_CODE, exclusion(sale("05", "500000")));
        assertEquals(RecordedSaleExclusion.MULTI_PARCEL_DEED, exclusion(with(ok, ok.saleDate(), "12086", "0101",
                true, false)));
        assertEquals(RecordedSaleExclusion.PRICE_BELOW_FLOOR, exclusion(sale("Q", "9999.99")));
        assertNull(exclusion(sale("Q", "10000")), "the floor itself counts");
        assertEquals(RecordedSaleExclusion.PRICE_BELOW_FLOOR, exclusion(new RecordedSale(1L, ok.saleDate(), null, "Q",
                null, 10L, "12086", "0101", null, "33139", false, false)));
        assertEquals(RecordedSaleExclusion.NOT_RESIDENTIAL, exclusion(with(ok, ok.saleDate(), "12086", "1100",
                false, false)));
        assertEquals(RecordedSaleExclusion.NOT_RESIDENTIAL, exclusion(with(ok, ok.saleDate(), "12086", null,
                false, false)));
    }

    @Test
    @DisplayName("Florida use codes are read from every county layout")
    void floridaUseCodes() {
        Map<String, Integer> layouts = Map.ofEntries(Map.entry("01", 1), Map.entry("1", 1), Map.entry("0101", 1),
                Map.entry("100", 1), Map.entry("135", 1), Map.entry("800", 8), Map.entry("1000", 10),
                Map.entry("00100", 1), Map.entry("08700", 87), Map.entry("000131", 1), Map.entry("001", 1),
                Map.entry("086", 86), Map.entry("01-04", 1), Map.entry(" 0407 ", 4), Map.entry("0", 0));
        layouts.forEach((code, use) -> assertEquals(use, RecordedSaleRules.floridaUseCode(code), code));
        for (String code : new String[] {null, "", "NN", "01A", "1234567"}) {
            assertNull(RecordedSaleRules.floridaUseCode(code), String.valueOf(code));
        }
    }

    @Test
    @DisplayName("Residential uses: Florida 01, 02, 04, 05, 08; Maricopa single family, condos, 2-4 units")
    void residentialUses() {
        for (String code : List.of("0101", "0200", "0407", "0500", "0802", "01-01", "4", "100")) {
            assertTrue(RecordedSaleRules.residential("12086", code), code);
        }
        for (String code : List.of("0000", "0300", "0600", "0700", "0900", "1100", "8700", "NN", "")) {
            assertFalse(RecordedSaleRules.residential("12086", code), code);
        }
        for (String code : List.of("0131", "0735", "0320", "0349")) {
            assertTrue(RecordedSaleRules.residential("04013", code), code);
        }
        for (String code : List.of("0197", "0716", "0261", "0411", "0801", "0310", "131")) {
            assertFalse(RecordedSaleRules.residential("04013", code), code);
        }
        assertFalse(RecordedSaleRules.residential(null, "0101"));
    }

    @Test
    @DisplayName("ZIP: the first 5 digits of a ZIP or ZIP+4; price per sq ft only for 200-20,000 sq ft")
    void zipAndPricePerSqft() {
        assertEquals("33139", RecordedSaleRules.zip5("33139"));
        assertEquals("33139", RecordedSaleRules.zip5(" 33139-1234 "));
        assertEquals("33139", RecordedSaleRules.zip5("331391234"));
        for (String zip : new String[] {null, "", "3313", "00000", "ABCDE", "33139-12"}) {
            assertNull(RecordedSaleRules.zip5(zip), String.valueOf(zip));
        }
        BigDecimal price = new BigDecimal("400000");
        assertNull(RecordedSaleRules.pricePerSqft(price, new BigDecimal("199.9")));
        assertEquals(0, new BigDecimal("2000").compareTo(RecordedSaleRules.pricePerSqft(price, new BigDecimal("200"))));
        assertEquals(0, new BigDecimal("20").compareTo(RecordedSaleRules.pricePerSqft(price, new BigDecimal("20000"))));
        assertNull(RecordedSaleRules.pricePerSqft(price, new BigDecimal("20000.5")));
        assertNull(RecordedSaleRules.pricePerSqft(price, null));
    }

    @Test
    @DisplayName("Sales are grouped by ZIP and month and by county and month, with medians as percentile_cont")
    void groupsByZipAndCounty() {
        RecordedSaleStatistics statistics = new RecordedSaleStatistics(MAPPING, RUN, FLOOR);
        statistics.accept(sale("Q", "300000"));
        statistics.accept(sale("Q", "500000"));
        statistics.accept(sale("01", "400000"));
        statistics.accept(sale("Q", "1000000"));
        // Broward parcel in the same ZIP, without a heated area
        statistics.accept(new RecordedSale(2L, LocalDate.of(2025, 10, 2), new BigDecimal("600000"), "Q", null, 11L,
                "12011", "01-01", null, "33139", false, false));
        // no ZIP: in the county row only
        statistics.accept(new RecordedSale(3L, LocalDate.of(2025, 10, 3), new BigDecimal("200000"), "Q", null, 10L,
                "12086", "0407", new BigDecimal("800"), "", false, false));
        // November, and excluded sales
        statistics.accept(with(sale("Q", "700000"), LocalDate.of(2025, 11, 1), "12086", "0101", false, false));
        statistics.accept(sale("U", "100"));
        statistics.accept(sale("ZZ", "500000"));
        statistics.accept(sale("ZZ", "500000"));

        assertEquals(10, statistics.read());
        assertEquals(7, statistics.qualified());
        assertEquals(3, statistics.excluded());
        assertEquals(1, statistics.withoutZip());
        assertEquals(1, statistics.withoutPricePerSqft());
        assertEquals(Map.of(RecordedSaleExclusion.EXCLUDED_CODE, 1, RecordedSaleExclusion.UNMAPPED_CODE, 2),
                statistics.exclusions());
        assertEquals(Map.of("12086 ZZ", 2), statistics.unmappedCodes());

        List<RecordedSaleMonth> months = statistics.months();
        assertEquals(List.of("COUNTY 12011 2025-10-01", "COUNTY 12086 2025-10-01", "COUNTY 12086 2025-11-01",
                "ZIP 33139 2025-10-01", "ZIP 33139 2025-11-01"), months.stream()
                .map(m -> m.level() + " " + m.code() + " " + m.month()).toList());
        RecordedSaleMonth zip = months.get(3);
        assertEquals(MarketGeographyLevel.ZIP, zip.level());
        assertEquals(5, zip.saleCount());
        assertEquals(new BigDecimal("500000.00"), zip.medianPrice());
        assertEquals(new BigDecimal("560000.00"), zip.averagePrice());
        // per sq ft of the four Miami-Dade sales of 1,500 sq ft: 200, 266.67, 333.33, 666.67
        assertEquals(new BigDecimal("300.00"), zip.medianPricePerSqft());
        assertEquals(10L, zip.countyId(), "linked to the county with most of its sales");
        RecordedSaleMonth miamiDade = months.get(1);
        assertEquals(5, miamiDade.saleCount());
        assertEquals(new BigDecimal("400000.00"), miamiDade.medianPrice());
        assertEquals(new BigDecimal("266.67"), miamiDade.medianPricePerSqft(),
                "median of 200, 250 (condo of 800 sq ft), 266.67, 333.33, 666.67");
        assertNull(months.get(0).medianPricePerSqft(), "no Broward sale has a heated area");
    }

    @Test
    @DisplayName("A ZIP shared evenly by two counties is linked to the one with the lower FIPS code")
    void zipTieGoesToLowerFips() {
        RecordedSaleStatistics statistics = new RecordedSaleStatistics(MAPPING, RUN, FLOOR);
        statistics.accept(sale("Q", "300000"));
        statistics.accept(new RecordedSale(2L, LocalDate.of(2025, 10, 2), new BigDecimal("600000"), "Q", null, 11L,
                "12011", "01-01", null, "33139", false, false));
        RecordedSaleMonth zip = statistics.months().get(2);
        assertEquals("33139", zip.code());
        assertEquals(11L, zip.countyId());
        assertEquals(new BigDecimal("450000.00"), zip.medianPrice());
    }
}
