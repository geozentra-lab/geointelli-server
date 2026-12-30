package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.geointelli.ai.property.service.entity.Sale;
import com.geointelli.ai.property.service.service.impl.SaleQualificationMapping.Decision;

/**
 * The one rule of a "qualified sale" in a property's sale history (SCRUM-228): a real, arm's-length market sale. It
 * reuses the reviewed per-county mapping of SCRUM-220 ({@link SaleQualificationMapping}) and its price floor, so a
 * sale counts here exactly when its code and description would let it into the monthly sale prices.
 *
 * <p>A sale is qualified when it has a date from {@link RecordedSaleRules#EARLIEST_SALE} to today (Eastern time, as
 * in the monthly sale prices), a price of at least {@link #PRICE_FLOOR}, a non-blank qualification code, and the
 * mapping decides {@link Decision#QUALIFIED} for that code in the property's county (description rules included).
 * The code is compared trimmed and upper-cased, as the comparables compare it. Everything else is left out: a blank
 * or unknown code, a county without a FIPS code or without rules (outside Florida and Maricopa), EXCLUDED and
 * MULTI_PARCEL codes, and dates before 1900 or in the future (data errors). Nothing is shown as "real" by default.
 *
 * <p>Unlike the monthly sale prices, it does not look for the same deed on other parcels (that needs the sales of
 * other properties, one more query per property) and does not check the land use: multi-parcel deeds are left out
 * through their code (DOR 05) and description rules only.
 */
@Component
public class QualifiedSaleRule {

    /** Below this price a recorded transfer is nominal ($0 or $100 deeds); same floor as SCRUM-220. */
    public static final BigDecimal PRICE_FLOOR = RecordedSaleRules.DEFAULT_PRICE_FLOOR;

    /** Newest sale first; on the same date the highest id first, unsaved sales last. */
    public static final Comparator<Sale> NEWEST_FIRST = Comparator
            .comparing(Sale::getSaleDate, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Sale::getId, Comparator.nullsLast(Comparator.reverseOrder()));

    private final SaleQualificationMapping mapping;
    private final Clock clock;

    /** Loads the reviewed mapping from the classpath once, at startup; "today" is the Eastern calendar date. */
    @Autowired
    public QualifiedSaleRule() {
        this(SaleQualificationMapping.load(), Clock.system(RecordedSaleRules.ZONE));
    }

    QualifiedSaleRule(SaleQualificationMapping mapping) {
        this(mapping, Clock.system(RecordedSaleRules.ZONE));
    }

    /** For tests: a fixed "today". */
    QualifiedSaleRule(SaleQualificationMapping mapping, Clock clock) {
        this.mapping = mapping;
        this.clock = clock;
    }

    /**
     * Whether a recorded sale is a qualified market sale.
     *
     * @param countyFips 5-digit FIPS code of the property's county, or null when unknown
     */
    public boolean isQualified(String countyFips, LocalDate saleDate, BigDecimal salePrice, String code,
            String description) {
        if (saleDate == null || saleDate.isBefore(RecordedSaleRules.EARLIEST_SALE)
                || saleDate.isAfter(LocalDate.now(clock.withZone(RecordedSaleRules.ZONE)))) {
            return false;
        }
        if (salePrice == null || salePrice.compareTo(PRICE_FLOOR) < 0) return false;
        if (countyFips == null || countyFips.isBlank()) return false;
        if (code == null || code.isBlank()) return false;
        return mapping.decide(countyFips.trim(), code.trim().toUpperCase(Locale.ROOT), description)
                == Decision.QUALIFIED;
    }

    /** Whether the sale is a qualified market sale of a property in the given county. */
    public boolean isQualified(Sale sale, String countyFips) {
        return sale != null && isQualified(countyFips, sale.getSaleDate(), sale.getSalePrice(),
                sale.getQualifiedFlag(), sale.getQualificationDescription());
    }

    /** The qualified sales of a property in the given county, newest first; empty when there are none. */
    public List<Sale> qualifiedNewestFirst(Collection<Sale> sales, String countyFips) {
        if (sales == null || sales.isEmpty()) return List.of();
        return sales.stream().filter(sale -> isQualified(sale, countyFips)).sorted(NEWEST_FIRST).toList();
    }

    /**
     * How many of the property's recorded sales this rule leaves out of its history; 0 when it has none. Lets a client
     * tell an empty history apart from a property that was never sold.
     */
    public int excludedCount(Collection<Sale> sales, String countyFips) {
        if (sales == null || sales.isEmpty()) return 0;
        return (int) sales.stream().filter(sale -> sale != null && !isQualified(sale, countyFips)).count();
    }
}
