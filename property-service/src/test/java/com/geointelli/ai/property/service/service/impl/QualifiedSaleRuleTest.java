package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.geointelli.ai.property.service.entity.Sale;

/** The shared "qualified sale" rule of a property's sale history (SCRUM-228), on the reviewed SCRUM-220 mapping. */
class QualifiedSaleRuleTest {

    private static final String SEMINOLE = "12117";
    private static final String MIAMI_DADE = "12086";
    private static final String MARICOPA = "04013";
    private static final LocalDate DATE = LocalDate.of(2024, 3, 10);
    private static final BigDecimal PRICE = new BigDecimal("420000");

    private final QualifiedSaleRule rule = new QualifiedSaleRule();

    private static Sale sale(Long id, LocalDate date, String price, String code, String description) {
        Sale sale = new Sale();
        sale.setId(id);
        sale.setSaleDate(date);
        sale.setSalePrice(price == null ? null : new BigDecimal(price));
        sale.setQualifiedFlag(code);
        sale.setQualificationDescription(description);
        return sale;
    }

    @ParameterizedTest(name = "{0} code ''{1}'' -> {2}")
    @CsvSource(delimiter = '|', textBlock = """
            12117 | 01  | true
            12117 | 02  | true
            12117 | ' 01 ' | true
            12117 | 30  | false
            12117 | 11  | false
            12117 | 12  | false
            12117 | 05  | false
            12117 | 99  | false
            12117 | ZZ  | false
            12086 | Q   | true
            12086 | q   | true
            12086 | ' q ' | true
            12086 | u   | false
            04013 | X   | true
            04013 | x   | true
            04013 | A1  | false
            04013 | a1  | false
            04013 | ' w4 ' | true
            06037 | 01  | false
            """)
    @DisplayName("The county's code rule, else the Florida-wide one, decides; unknown codes and counties are left out")
    void codeDecides(String fips, String code, boolean qualified) {
        assertThat(rule.isQualified(fips, DATE, PRICE, code, null)).isEqualTo(qualified);
    }

    @Test
    @DisplayName("A blank or missing code is never qualified")
    void blankCode() {
        assertThat(rule.isQualified(SEMINOLE, DATE, PRICE, null, null)).isFalse();
        assertThat(rule.isQualified(SEMINOLE, DATE, PRICE, "", null)).isFalse();
        assertThat(rule.isQualified(SEMINOLE, DATE, PRICE, "   ", null)).isFalse();
    }

    @Test
    @DisplayName("A county without a FIPS code has no qualified sale")
    void unknownCounty() {
        assertThat(rule.isQualified(null, DATE, PRICE, "01", null)).isFalse();
        assertThat(rule.isQualified(" ", DATE, PRICE, "01", null)).isFalse();
    }

    @Test
    @DisplayName("$0, $100 and other sales under the $10,000 floor are left out, even with a qualified code")
    void priceFloor() {
        assertThat(rule.isQualified(SEMINOLE, DATE, null, "01", null)).isFalse();
        assertThat(rule.isQualified(SEMINOLE, DATE, BigDecimal.ZERO, "01", null)).isFalse();
        assertThat(rule.isQualified(SEMINOLE, DATE, new BigDecimal("100"), "01", null)).isFalse();
        assertThat(rule.isQualified(SEMINOLE, DATE, new BigDecimal("9999.99"), "01", null)).isFalse();
        assertThat(rule.isQualified(SEMINOLE, DATE, new BigDecimal("10000"), "01", null)).isTrue();
        assertThat(QualifiedSaleRule.PRICE_FLOOR).isEqualByComparingTo(RecordedSaleRules.DEFAULT_PRICE_FLOOR);
    }

    @Test
    @DisplayName("A sale without a date is left out")
    void missingDate() {
        assertThat(rule.isQualified(SEMINOLE, null, PRICE, "01", null)).isFalse();
    }

    @Test
    @DisplayName("A sale dated after today or before 1900 is a data error and is left out; both bounds are included")
    void dateBounds() {
        // 2026-12-26 02:00 UTC is still December 25 in Eastern time
        QualifiedSaleRule onChristmas = new QualifiedSaleRule(SaleQualificationMapping.load(),
                Clock.fixed(Instant.parse("2026-12-26T02:00:00Z"), ZoneOffset.UTC));

        assertThat(onChristmas.isQualified(SEMINOLE, LocalDate.of(2026, 12, 25), PRICE, "01", null)).isTrue();
        assertThat(onChristmas.isQualified(SEMINOLE, LocalDate.of(2026, 12, 26), PRICE, "01", null)).isFalse();
        assertThat(onChristmas.isQualified(SEMINOLE, LocalDate.of(2099, 1, 1), PRICE, "01", null)).isFalse();
        assertThat(onChristmas.isQualified(SEMINOLE, RecordedSaleRules.EARLIEST_SALE, PRICE, "01", null)).isTrue();
        assertThat(onChristmas.isQualified(SEMINOLE, LocalDate.of(1899, 12, 31), PRICE, "01", null)).isFalse();
    }

    @Test
    @DisplayName("A lower-case code still gets its county's description rules")
    void lowerCaseCodeWithDescriptionRule() {
        assertThat(rule.isQualified(MIAMI_DADE, DATE, PRICE, "q", "Sales which are qualified")).isTrue();
        assertThat(rule.isQualified(MIAMI_DADE, DATE, PRICE, " q ", "QUAL ON DOS, MULTI-PARCEL")).isFalse();
    }

    @Test
    @DisplayName("The excluded count is every recorded sale the history leaves out")
    void excludedCount() {
        List<Sale> history = List.of(
                sale(1L, LocalDate.of(2024, 3, 10), "420000", "01", null),
                sale(2L, LocalDate.of(2021, 6, 2), "100", "11", "Corrective deed"),
                sale(3L, LocalDate.of(2019, 1, 15), "350000", "30", "Between relatives"),
                sale(4L, null, "300000", "01", null),
                sale(5L, LocalDate.of(2003, 9, 30), "190000", "02", null));

        assertThat(rule.excludedCount(history, SEMINOLE)).isEqualTo(3);
        assertThat(rule.excludedCount(history, "06037")).as("county without rules").isEqualTo(5);
        assertThat(rule.excludedCount(history, null)).as("county without a FIPS code").isEqualTo(5);
        assertThat(rule.excludedCount(List.of(), SEMINOLE)).isZero();
        assertThat(rule.excludedCount(null, SEMINOLE)).isZero();
        assertThat(rule.excludedCount(history, SEMINOLE) + rule.qualifiedNewestFirst(history, SEMINOLE).size())
                .isEqualTo(history.size());
    }

    @Test
    @DisplayName("A description rule makes a qualified code stricter: multi-parcel or changed property")
    void descriptionRules() {
        assertThat(rule.isQualified(MIAMI_DADE, DATE, PRICE, "Q", "Sales which are qualified")).isTrue();
        assertThat(rule.isQualified(MIAMI_DADE, DATE, PRICE, "Q", "QUAL ON DOS, MULTI-PARCEL")).isFalse();
        assertThat(rule.isQualified(MIAMI_DADE, DATE, PRICE, "Q", "Qual on DOS, but significant phy change"))
                .isFalse();
        assertThat(rule.isQualified(SEMINOLE, DATE, PRICE, "01",
                "Arm's length transaction transferring multiple parcels")).isFalse();
    }

    @Test
    @DisplayName("The Sale overload reads the date, price, code and description of the entity")
    void saleOverload() {
        assertThat(rule.isQualified(sale(1L, DATE, "420000", "01", null), SEMINOLE)).isTrue();
        assertThat(rule.isQualified(sale(1L, DATE, "350000", "30", "Between relatives"), SEMINOLE)).isFalse();
        assertThat(rule.isQualified(null, SEMINOLE)).isFalse();
        assertThat(rule.isQualified(sale(1L, DATE, "420000", "X", null), MARICOPA)).isTrue();
    }

    @Test
    @DisplayName("Only the qualified sales are kept, newest first")
    void qualifiedNewestFirst() {
        Sale a = sale(1L, LocalDate.of(2024, 3, 10), "420000", "01", null);
        Sale b = sale(2L, LocalDate.of(2021, 6, 2), "100", "11", "Corrective deed");
        Sale c = sale(3L, LocalDate.of(2019, 1, 15), "350000", "30", "Between relatives");
        Sale d = sale(4L, LocalDate.of(2015, 5, 1), "2000000", "05", null);
        Sale e = sale(5L, LocalDate.of(2012, 8, 20), "150000", "12", null);
        Sale f = sale(6L, LocalDate.of(2008, 2, 11), "280000", "ZZ", null);
        Sale g = sale(7L, LocalDate.of(2003, 9, 30), "190000", "02", null);
        Sale undated = sale(8L, null, "300000", "01", null);

        List<Sale> history = new ArrayList<>(List.of(g, b, undated, e, a, f, c, d));

        assertThat(rule.qualifiedNewestFirst(history, SEMINOLE)).containsExactly(a, g);
        assertThat(history).hasSize(8);
    }

    @Test
    @DisplayName("Two qualified sales on the same date: the highest id first")
    void sameDate() {
        Sale older = sale(10L, DATE, "300000", "01", null);
        Sale newer = sale(11L, DATE, "310000", "01", null);
        assertThat(rule.qualifiedNewestFirst(List.of(older, newer), SEMINOLE)).containsExactly(newer, older);
    }

    @Test
    @DisplayName("No sales, null sales, or a county without rules: an empty history")
    void emptyHistory() {
        assertThat(rule.qualifiedNewestFirst(null, SEMINOLE)).isEmpty();
        assertThat(rule.qualifiedNewestFirst(List.of(), SEMINOLE)).isEmpty();
        assertThat(rule.qualifiedNewestFirst(List.of(sale(1L, DATE, "420000", "01", null)), null)).isEmpty();
        assertThat(rule.qualifiedNewestFirst(List.of(sale(1L, DATE, "420000", "01", null)), "06037")).isEmpty();
    }
}
