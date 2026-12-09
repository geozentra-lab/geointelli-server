package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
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
import com.geointelli.ai.property.service.repository.JdbcRecordedSaleRepository;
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

    /** First day read for the windows; with {@link #countedFrom}, null when every sale read is counted. */
    private final LocalDate readFrom;
    /** First day of the chunk: earlier sales (look-back) only fill the 3-month windows (SCRUM-221). */
    private final LocalDate countedFrom;

    public RecordedSaleStatistics(SaleQualificationMapping mapping, LocalDate runDate, BigDecimal priceFloor) {
        this(mapping, runDate, priceFloor, null, null);
    }

    /**
     * @param readFrom    first day of the look-back months read for the 3-month windows
     * @param countedFrom first day of the chunk's months: only sales from it on are counted and give monthly rows
     */
    public RecordedSaleStatistics(SaleQualificationMapping mapping, LocalDate runDate, BigDecimal priceFloor,
                                  LocalDate readFrom, LocalDate countedFrom) {
        this.mapping = mapping;
        this.runDate = runDate;
        this.priceFloor = priceFloor;
        this.readFrom = readFrom;
        this.countedFrom = countedFrom;
    }

    @Override
    public void accept(RecordedSale sale) {
        if (lookBack(sale)) {
            // SCRUM-221: counted with its own chunk; here it only fills the windows ending in this chunk
            if (RecordedSaleRules.exclusion(sale, mapping, runDate, priceFloor) == null) group(sale);
            return;
        }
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
        if (group(sale) == null) withoutPricePerSqft++;
        if (RecordedSaleRules.zip5(sale.zip()) == null) withoutZip++;
    }

    /** Adds a qualified sale to its county and ZIP groups of its month; returns its price per sq ft or null. */
    private BigDecimal group(RecordedSale sale) {
        LocalDate month = sale.saleDate().withDayOfMonth(1);
        BigDecimal perSqft = RecordedSaleRules.pricePerSqft(sale.price(), sale.heatedArea());
        countyFips.put(sale.countyId(), sale.countyFips());
        add(new Key(MarketGeographyLevel.COUNTY, sale.countyFips(), month), sale, perSqft);
        String zip = RecordedSaleRules.zip5(sale.zip());
        if (zip != null) add(new Key(MarketGeographyLevel.ZIP, zip, month), sale, perSqft);
        return perSqft;
    }

    /** A sale of the look-back months; sales with invalid dates (first chunk) are never look-back. */
    private boolean lookBack(RecordedSale sale) {
        return countedFrom != null && sale.saleDate() != null && !sale.saleDate().isBefore(readFrom)
                && sale.saleDate().isBefore(countedFrom);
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
     * One row per ZIP and month and per county and month of the chunk with at least one qualified sale, ordered by
     * level, code and month. A ZIP row is linked to the county with the most of its sales (the lowest FIPS code on a
     * tie). Look-back months give no row.
     */
    public List<RecordedSaleMonth> months() {
        Map<Key, Group> counted = new HashMap<>();
        groups.forEach((key, group) -> {
            if (countedFrom == null || !key.month().isBefore(countedFrom)) counted.put(key, group);
        });
        return rows(counted);
    }

    /**
     * SCRUM-221: one row per ZIP and per county for each month {@code first} to {@code last} whose 3-month window
     * (the month and the 2 before) has at least one qualified sale. The figures come from the window's sales
     * together, never from the monthly figures: a median of medians is not the median. The row's month is the
     * window's last month.
     */
    public List<RecordedSaleMonth> windows(YearMonth first, YearMonth last) {
        Map<Key, Group> windows = new HashMap<>();
        groups.forEach((key, group) -> {
            YearMonth month = YearMonth.from(key.month());
            for (int i = 0; i < JdbcRecordedSaleRepository.WINDOW_MONTHS; i++) {
                YearMonth end = month.plusMonths(i);
                if (end.isBefore(first) || end.isAfter(last)) continue;
                Group window = windows.computeIfAbsent(new Key(key.level(), key.code(), end.atDay(1)),
                        k -> new Group());
                window.prices.addAll(group.prices);
                window.pricesPerSqft.addAll(group.pricesPerSqft);
                group.salesByCounty.forEach((county, count) -> window.salesByCounty.merge(county, count, Integer::sum));
            }
        });
        return rows(windows);
    }

    private List<RecordedSaleMonth> rows(Map<Key, Group> selected) {
        List<RecordedSaleMonth> rows = new ArrayList<>(selected.size());
        selected.forEach((key, group) -> rows.add(new RecordedSaleMonth(key.level(), key.code(), county(group),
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
