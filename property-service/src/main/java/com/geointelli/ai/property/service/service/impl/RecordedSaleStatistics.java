package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.enums.RecordedSaleExclusion;
import com.geointelli.ai.property.service.repository.RecordedSale;
import com.geointelli.ai.property.service.repository.RecordedSaleMonth;

/**
 * Applies the rules to the sales of a range of months and groups the qualified ones by ZIP and month and by county and
 * month (SCRUM-220). Counts every exclusion, and every unmapped code by county.
 */
public final class RecordedSaleStatistics implements Consumer<RecordedSale> {

    private record Key(MarketGeographyLevel level, String code, LocalDate month) { }

    private static final class Group {
        private final List<BigDecimal> prices = new ArrayList<>();
        private final List<BigDecimal> pricesPerSqft = new ArrayList<>();
        private final Map<Long, Integer> salesByCounty = new HashMap<>();
    }

    private final SaleQualificationMapping mapping;
    private final LocalDate runDate;
    private final BigDecimal priceFloor;
    private final Map<Key, Group> groups = new HashMap<>();
    private final Map<Long, String> countyFips = new HashMap<>();
    private final EnumMap<RecordedSaleExclusion, Integer> exclusions = new EnumMap<>(RecordedSaleExclusion.class);
    private final Map<String, Integer> unmappedCodes = new TreeMap<>();
    private int read;
    private int qualified;
    private int withoutZip;
    private int withoutPricePerSqft;

    public RecordedSaleStatistics(SaleQualificationMapping mapping, LocalDate runDate, BigDecimal priceFloor) {
        this.mapping = mapping;
        this.runDate = runDate;
        this.priceFloor = priceFloor;
    }

    @Override
    public void accept(RecordedSale sale) {
        read++;
        RecordedSaleExclusion exclusion = RecordedSaleRules.exclusion(sale, mapping, runDate, priceFloor);
        if (exclusion != null) {
            exclusions.merge(exclusion, 1, Integer::sum);
            if (exclusion == RecordedSaleExclusion.UNMAPPED_CODE) {
                unmappedCodes.merge(unmappedKey(sale.countyFips(), sale.code().trim()), 1, Integer::sum);
            }
            return;
        }
        qualified++;
        LocalDate month = sale.saleDate().withDayOfMonth(1);
        BigDecimal perSqft = RecordedSaleRules.pricePerSqft(sale.price(), sale.heatedArea());
        if (perSqft == null) withoutPricePerSqft++;
        countyFips.put(sale.countyId(), sale.countyFips());
        add(new Key(MarketGeographyLevel.COUNTY, sale.countyFips(), month), sale, perSqft);
        String zip = RecordedSaleRules.zip5(sale.zip());
        if (zip == null) {
            withoutZip++;
        } else {
            add(new Key(MarketGeographyLevel.ZIP, zip, month), sale, perSqft);
        }
    }

    private void add(Key key, RecordedSale sale, BigDecimal perSqft) {
        Group group = groups.computeIfAbsent(key, k -> new Group());
        group.prices.add(sale.price());
        if (perSqft != null) group.pricesPerSqft.add(perSqft);
        group.salesByCounty.merge(sale.countyId(), 1, Integer::sum);
    }

    /** Key of an unmapped code in {@link #unmappedCodes()}: county FIPS, a space, then the code. */
    public static String unmappedKey(String countyFips, String code) {
        return countyFips + " " + code;
    }

    /**
     * One row per ZIP and month and per county and month with at least one qualified sale, ordered by level, code
     * and month. A ZIP row is linked to the county with the most of its sales (the lowest FIPS code on a tie).
     */
    public List<RecordedSaleMonth> months() {
        List<RecordedSaleMonth> rows = new ArrayList<>(groups.size());
        groups.forEach((key, group) -> rows.add(new RecordedSaleMonth(key.level(), key.code(), county(group),
                key.month(), group.prices.size(), median(group.prices, 2), average(group.prices),
                group.pricesPerSqft.isEmpty() ? null : median(group.pricesPerSqft, 2))));
        rows.sort(Comparator.comparing(RecordedSaleMonth::level).thenComparing(RecordedSaleMonth::code)
                .thenComparing(RecordedSaleMonth::month));
        return rows;
    }

    private long county(Group group) {
        return group.salesByCounty.entrySet().stream()
                .max(Comparator.<Map.Entry<Long, Integer>>comparingInt(Map.Entry::getValue)
                        .thenComparing(e -> countyFips.get(e.getKey()), Comparator.reverseOrder()))
                .orElseThrow().getKey();
    }

    /** Median as PostgreSQL's {@code percentile_cont(0.5)}: the mean of the two middle values of an even count. */
    static BigDecimal median(List<BigDecimal> values, int scale) {
        List<BigDecimal> sorted = new ArrayList<>(values);
        sorted.sort(null);
        int middle = sorted.size() / 2;
        BigDecimal median = sorted.size() % 2 == 1 ? sorted.get(middle)
                : sorted.get(middle - 1).add(sorted.get(middle)).divide(BigDecimal.valueOf(2));
        return median.setScale(scale, RoundingMode.HALF_UP);
    }

    static BigDecimal average(List<BigDecimal> values) {
        BigDecimal sum = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return sum.divide(BigDecimal.valueOf(values.size()), 2, RoundingMode.HALF_UP);
    }

    public int read() { return read; }
    public int qualified() { return qualified; }
    public int excluded() { return read - qualified; }
    /** Qualified sales whose address has no usable ZIP: in the county rows only. */
    public int withoutZip() { return withoutZip; }
    /** Qualified sales without a heated area of 200-20,000 sq ft: in the prices, not in the price per sq ft. */
    public int withoutPricePerSqft() { return withoutPricePerSqft; }
    public Map<RecordedSaleExclusion, Integer> exclusions() { return Map.copyOf(exclusions); }
    public Map<String, Integer> unmappedCodes() { return Map.copyOf(unmappedCodes); }
}
