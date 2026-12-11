package com.geointelli.ai.property.service.service.impl;

import static com.geointelli.ai.property.service.service.MarketInventoryDemandService.MIN_SAMPLE;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.geointelli.ai.property.service.dto.MapHeatmapDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.CountyDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.LegendDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.MetricDefinitionDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.MetricValueDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.SourcesDTO;
import com.geointelli.ai.property.service.dto.MapHeatmapDTO.ZipFeatureDTO;
import com.geointelli.ai.property.service.repository.HeatmapReader;
import com.geointelli.ai.property.service.repository.HeatmapReader.CountyRow;
import com.geointelli.ai.property.service.repository.HeatmapReader.CountySaleMonth;
import com.geointelli.ai.property.service.repository.HeatmapReader.ListingMonth;
import com.geointelli.ai.property.service.repository.HeatmapReader.RentObservation;
import com.geointelli.ai.property.service.repository.HeatmapReader.SaleWindow;
import com.geointelli.ai.property.service.repository.HeatmapReader.SourceCoverage;
import com.geointelli.ai.property.service.repository.HeatmapReader.ZipArea;
import com.geointelli.ai.property.service.repository.JdbcRecordedSaleRepository;
import com.geointelli.ai.property.service.service.MapHeatmapService;

/**
 * Builds the ZIP heatmap of a county (SCRUM-215) from the rows of {@link HeatmapReader}: one listing provider, one
 * rent provider and one sale source (SCRUM-221) are chosen for the whole county, then each ZIP gets its values with
 * their period, source and status. The rules are those of {@link MapHeatmapService}; the reasons name the provider,
 * the ZIP and the period, so an empty value never reads as zero.
 */
@Service
public class MapHeatmapServiceImpl implements MapHeatmapService {

    static final String PRICE = "price";
    static final String PRICE_PER_SQFT = "pricePerSqft";
    static final String ACTIVE_LISTINGS = "activeListings";
    static final String PRICE_CHANGE = "priceChange12m";
    static final String RENT = "rent";
    static final String GROSS_YIELD = "grossYield";
    static final String SALE_PRICE = "salePrice";
    static final String SALE_PRICE_PER_SQFT = "salePricePerSqft";
    static final String HOMES_SOLD = "homesSold";
    static final String SALE_PRICE_CHANGE = "salePriceChange12m";

    private static final String USD = "USD";
    private static final String USD_PER_SQFT = "USD_PER_SQFT";
    private static final String COUNT = "COUNT";
    private static final String PERCENT = "PERCENT";
    private static final String USD_PER_MONTH = "USD_PER_MONTH";

    /** The values of each ZIP, in display order. */
    static final List<MetricDefinitionDTO> METRICS = List.of(
            new MetricDefinitionDTO(PRICE, "Median listing price", USD, "Median asking price of the homes for sale "
                    + "in the ZIP's newest month with listing figures"),
            new MetricDefinitionDTO(PRICE_PER_SQFT, "Median price per sqft", USD_PER_SQFT, "Median asking price per "
                    + "square foot of the homes for sale in the same month"),
            new MetricDefinitionDTO(ACTIVE_LISTINGS, "Homes for sale", COUNT, "Active listings of the same month"),
            new MetricDefinitionDTO(PRICE_CHANGE, "12 month price change", PERCENT, "Median asking price of the same "
                    + "month compared with the same month one year earlier, in percent"),
            new MetricDefinitionDTO(RENT, "Median rent", USD_PER_MONTH, "Median rent per month of the ZIP's newest "
                    + "calendar month with a rent, all sizes together"),
            new MetricDefinitionDTO(GROSS_YIELD, "Estimated gross rental yield", PERCENT, "Median rent x 12 divided by "
                    + "the median asking price, times 100, each from its newest calendar month and at most "
                    + MAX_YIELD_MONTHS_APART + " months apart: an estimate from two sources, before vacancy, expenses "
                    + "and financing"),
            new MetricDefinitionDTO(SALE_PRICE, "Median sale price", USD, "Median price of the qualified sales "
                    + "recorded in the ZIP over the county's 3-month sale window"),
            new MetricDefinitionDTO(SALE_PRICE_PER_SQFT, "Sale price per sqft", USD_PER_SQFT, "Median sale price per "
                    + "square foot of heated area over the same window"),
            new MetricDefinitionDTO(HOMES_SOLD, "Homes sold", COUNT, "Qualified sales recorded in the ZIP over the "
                    + "same window"),
            new MetricDefinitionDTO(SALE_PRICE_CHANGE, "12 month sale price change", PERCENT, "Median sale price of "
                    + "the window compared with the same 3 months one year earlier, in percent"));

    private static final String ASKING = "ASKING";
    private static final Pattern COUNTY_FIPS = Pattern.compile("[0-9]{5}");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);

    private final HeatmapReader reader;
    private final Clock clock;

    @Autowired
    public MapHeatmapServiceImpl(HeatmapReader reader) {
        this(reader, Clock.system(RecordedSaleRules.ZONE));
    }

    MapHeatmapServiceImpl(HeatmapReader reader, Clock clock) {
        this.reader = reader;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public MapHeatmapDTO getHeatmap(String county, String source, String saleSource) {
        if (county == null || county.isBlank()) throw new IllegalArgumentException("county is required");
        String fips = county.trim();
        if (!COUNTY_FIPS.matcher(fips).matches()) {
            throw new IllegalArgumentException("county must be a five-digit county FIPS code, e.g. 12086");
        }
        CountyRow row = reader.county(fips).orElseThrow(() -> new IllegalArgumentException("Unknown county: " + fips));
        String requested = code(source);
        String requestedSales = code(saleSource);
        String place = row.name() + ", " + row.stateCode();

        MapHeatmapDTO result = new MapHeatmapDTO();
        result.setCounty(new CountyDTO(row.fips(), row.name(), row.stateCode()));
        result.getMetrics().addAll(METRICS);

        if (!reader.hasTable(HeatmapReader.ZCTA_TABLE)) {
            // migration V62 not applied on this database: the same answer as a county without ZIP areas
            result.setMessage("ZIP areas are not set up on this server yet (migration V62 not applied)");
            addLegend(result);
            return result;
        }
        List<ZipArea> zips = reader.zipAreas(fips, OUTLINE_TOLERANCE_DEGREES);
        if (zips.isEmpty()) {
            result.setMessage("No ZIP areas (Census ZCTA) are loaded for " + place);
            addLegend(result);
            return result;
        }

        Listings listings = listings(result.getSources(), fips, requested, place);
        Rents rents = rents(result.getSources(), fips, place);
        Sales sales = sales(result.getSources(), fips, requestedSales, place);
        for (ZipArea zip : zips) {
            result.getFeatures().add(feature(zip, listings, rents, sales));
        }
        result.setCount(result.getFeatures().size());
        addLegend(result);
        if (listings.months().isEmpty() && rents.observations().isEmpty() && sales.windows().isEmpty()) {
            List<String> asked = new ArrayList<>();
            if (requested != null) asked.add("listings asked from " + requested);
            if (requestedSales != null) asked.add("sales asked from " + requestedSales);
            result.setMessage("No ZIP-level listing, rent or sale evidence is available for the ZIPs of " + place
                    + (asked.isEmpty() ? "" : " (" + String.join(", ", asked) + ")"));
        }
        return result;
    }

    private static String code(String source) {
        return source == null || source.isBlank() ? null : source.trim().toUpperCase(Locale.ROOT);
    }

    // ---------------------------------------------------------------- providers

    /**
     * The listing provider and its newest month per ZIP.
     *
     * @param missing why a ZIP without a month has no listing values
     */
    private record Listings(String source, Map<String, ListingMonth> months, Function<String, String> missing) {
    }

    /**
     * The rent provider, its rent type and its newest calendar month's median rent per ZIP.
     *
     * @param missing why a ZIP without a rent has no rent value
     */
    private record Rents(String source, String type, Map<String, RentObservation> observations,
            Function<String, String> missing) {
    }

    /**
     * The sale source, the county's window and each ZIP's figures for it and for the same window one year earlier.
     *
     * @param windowStart first day of the window; null when there is none
     * @param windowEnd   last day of the window; null when there is none
     * @param missing     why a ZIP without a window row has no sale values
     */
    private record Sales(String source, LocalDate windowStart, LocalDate windowEnd, Map<String, SaleWindow> windows,
            Map<String, SaleWindow> previous, Function<String, String> missing) {
    }

    private Listings listings(SourcesDTO sources, String fips, String requested, String place) {
        if (!reader.hasTable(HeatmapReader.MARKET_TABLE)) {
            return new Listings(null, Map.of(),
                    zip -> "Market evidence is not set up on this server yet (migration V48 not applied)");
        }
        List<SourceCoverage> coverage = reader.listingSources(fips);
        String chosen = requested != null ? requested : widest(coverage).map(SourceCoverage::source).orElse(null);
        sources.setMarket(chosen);
        coverage.stream().filter(c -> c.source().equals(chosen)).findFirst()
                .ifPresent(c -> sources.setMarketZips(c.zipCount()));
        coverage.stream().map(SourceCoverage::source).filter(s -> !s.equals(chosen)).sorted()
                .forEach(sources.getOtherMarketSources()::add);
        if (chosen == null) {
            return new Listings(null, Map.of(), zip -> "No listing evidence (ACTUAL observations of one calendar "
                    + "month) is imported for the ZIPs of " + place);
        }
        Map<String, ListingMonth> months = reader.newestListingMonths(fips, chosen).stream()
                .collect(Collectors.toMap(ListingMonth::zcta, m -> m, (first, second) -> first));
        return new Listings(chosen, months, zip -> "No ACTUAL calendar-month listing evidence from " + chosen
                + " for ZIP " + zip);
    }

    private Rents rents(SourcesDTO sources, String fips, String place) {
        if (!reader.hasTable(HeatmapReader.RENT_TABLE)) {
            return new Rents(null, null, Map.of(),
                    zip -> "Rent evidence is not set up on this server yet (migration V60 not applied)");
        }
        List<SourceCoverage> coverage = reader.rentSources(fips);
        Optional<SourceCoverage> chosen = widest(coverage);
        coverage.stream().filter(c -> chosen.isEmpty() || !c.equals(chosen.get()))
                .map(c -> c.source() + " (" + c.evidenceType() + ")").sorted()
                .forEach(sources.getOtherRentSources()::add);
        if (chosen.isEmpty()) {
            return new Rents(null, null, Map.of(), zip -> "No actual monthly median rent of all home sizes over one "
                    + "calendar month is imported for the ZIPs of " + place + " (estimates, annual amounts, "
                    + "per-bedroom figures and rows of other periods, e.g. ACS 5-year figures, are not used)");
        }
        SourceCoverage rent = chosen.get();
        sources.setRent(rent.source());
        sources.setRentType(rent.evidenceType());
        sources.setRentZips(rent.zipCount());
        Map<String, RentObservation> observations = reader.newestRents(fips, rent.source(), rent.evidenceType())
                .stream().collect(Collectors.toMap(RentObservation::zcta, o -> o, (first, second) -> first));
        return new Rents(rent.source(), rent.evidenceType(), observations, zip -> "No actual monthly median rent of "
                + "all home sizes over one calendar month from " + rent.source() + " (" + rent.evidenceType()
                + ") for ZIP " + zip);
    }

    /**
     * SCRUM-221: the sale source (requested, or covering the most ZIPs), the county's window and the ZIP rows of that
     * window and of the same window one year earlier. Never another source for a ZIP the chosen one lacks.
     */
    private Sales sales(SourcesDTO sources, String fips, String requested, String place) {
        if (!reader.hasTable(HeatmapReader.MARKET_TABLE)) {
            return new Sales(null, null, null, Map.of(), Map.of(),
                    zip -> "Market evidence is not set up on this server yet (migration V48 not applied)");
        }
        List<SourceCoverage> coverage = reader.saleSources(fips);
        String chosen = requested != null ? requested : widest(coverage).map(SourceCoverage::source).orElse(null);
        sources.setSale(chosen);
        coverage.stream().filter(c -> c.source().equals(chosen)).findFirst()
                .ifPresent(c -> sources.setSaleZips(c.zipCount()));
        coverage.stream().map(SourceCoverage::source).filter(s -> !s.equals(chosen)).sorted()
                .forEach(sources.getOtherSaleSources()::add);
        if (chosen == null) {
            return new Sales(null, null, null, Map.of(), Map.of(), zip -> "No sale figures over 3 calendar months "
                    + "(ACTUAL SALE observations) are available for the ZIPs of " + place);
        }
        Optional<YearMonth> last = windowEnd(fips, chosen);
        if (last.isEmpty()) {
            return new Sales(chosen, null, null, Map.of(), Map.of(), zip -> "No 3-month sale window from " + chosen
                    + " ends on a complete month before " + YearMonth.now(clock) + " for the ZIPs of " + place);
        }
        LocalDate windowStart = last.get().minusMonths(JdbcRecordedSaleRepository.WINDOW_MONTHS - 1L).atDay(1);
        LocalDate windowEnd = last.get().atEndOfMonth();
        sources.setSaleWindowStart(windowStart);
        sources.setSaleWindowEnd(windowEnd);
        Map<String, SaleWindow> windows = byZip(reader.saleWindows(fips, chosen, windowEnd));
        Map<String, SaleWindow> previous = byZip(reader.saleWindows(fips, chosen,
                last.get().minusYears(1).atEndOfMonth()));
        String window = window(windowStart, windowEnd);
        return new Sales(chosen, windowStart, windowEnd, windows, previous, zip -> "No sale recorded by " + chosen
                + " for ZIP " + zip + " in " + window);
    }

    /**
     * The last month of the county's sale window: the newest window end of the source before the current month whose
     * month is complete (see {@link MapHeatmapService}).
     */
    private Optional<YearMonth> windowEnd(String fips, String source) {
        YearMonth current = YearMonth.now(clock);
        Map<YearMonth, Integer> monthly = reader.countySaleMonths(fips, monthlySource(source)).stream()
                .collect(Collectors.toMap(m -> YearMonth.from(m.month()), CountySaleMonth::saleCount,
                        (first, second) -> first));
        for (LocalDate end : reader.saleWindowEnds(fips, source)) {
            YearMonth month = YearMonth.from(end);
            if (month.isBefore(current) && complete(month, monthly)) return Optional.of(month);
        }
        return Optional.empty();
    }

    /** The 1-month series a 3-month source is checked with: ours is {@value JdbcRecordedSaleRepository#SOURCE}. */
    static String monthlySource(String windowSource) {
        return JdbcRecordedSaleRepository.WINDOW_SOURCE.equals(windowSource) ? JdbcRecordedSaleRepository.SOURCE
                : windowSource;
    }

    /**
     * Whether the county's sales of the month are at least half the median of its monthly sales over the
     * {@value MapHeatmapService#SALE_COMPLETENESS_MONTHS} months before. Months without a county row are left out of
     * the median; with no month before to compare with, the month is complete.
     */
    static boolean complete(YearMonth month, Map<YearMonth, Integer> monthly) {
        List<Integer> before = new ArrayList<>();
        for (int i = 1; i <= SALE_COMPLETENESS_MONTHS; i++) {
            Integer count = monthly.get(month.minusMonths(i));
            if (count != null) before.add(count);
        }
        if (before.isEmpty()) return true;
        before.sort(null);
        int middle = before.size() / 2;
        double median = before.size() % 2 == 1 ? before.get(middle)
                : (before.get(middle - 1) + before.get(middle)) / 2.0;
        return monthly.getOrDefault(month, 0) * 2.0 >= median;
    }

    private static Map<String, SaleWindow> byZip(List<SaleWindow> rows) {
        return rows.stream().collect(Collectors.toMap(SaleWindow::zcta, w -> w, (first, second) -> first));
    }

    /**
     * The provider covering the most ZIPs; on a tie ASKING rents before ACHIEVED ones (as the area summary of
     * SCRUM-217), then the first by code.
     */
    private static Optional<SourceCoverage> widest(List<SourceCoverage> coverage) {
        return coverage.stream().min(Comparator.comparingInt(SourceCoverage::zipCount).reversed()
                .thenComparingInt(c -> ASKING.equals(c.evidenceType()) ? 0 : 1)
                .thenComparing(SourceCoverage::source)
                .thenComparing(c -> Objects.requireNonNullElse(c.evidenceType(), "")));
    }

    // ---------------------------------------------------------------- values of one ZIP

    private static ZipFeatureDTO feature(ZipArea zip, Listings listings, Rents rents, Sales sales) {
        ZipFeatureDTO feature = new ZipFeatureDTO();
        feature.setZcta(zip.zcta());
        feature.setLandAreaM2(zip.landAreaM2());
        feature.setGeometry(zip.geometry());
        feature.setLabelPoint(zip.labelPoint());
        ListingMonth month = listings.months().get(zip.zcta());

        Map<String, MetricValueDTO> metrics = feature.getMetrics();
        MetricValueDTO price = askingFigure(listings, zip.zcta(), month,
                month == null ? null : month.medianAskingPrice(), USD, "median asking price");
        metrics.put(PRICE, price);
        metrics.put(PRICE_PER_SQFT, askingFigure(listings, zip.zcta(), month,
                month == null ? null : month.medianAskingPricePerSqft(), USD_PER_SQFT,
                "median asking price per square foot"));
        metrics.put(ACTIVE_LISTINGS, activeListings(listings, zip.zcta(), month));
        metrics.put(PRICE_CHANGE, priceChange(listings, zip.zcta(), month));
        MetricValueDTO rent = rent(rents, zip.zcta());
        metrics.put(RENT, rent);
        metrics.put(GROSS_YIELD, grossYield(price, rent));

        SaleWindow window = sales.windows().get(zip.zcta());
        metrics.put(SALE_PRICE, saleFigure(sales, zip.zcta(), window,
                window == null ? null : window.medianSalePrice(), USD, "median sale price"));
        metrics.put(SALE_PRICE_PER_SQFT, saleFigure(sales, zip.zcta(), window,
                window == null ? null : window.medianSalePricePerSqft(), USD_PER_SQFT,
                "median sale price per square foot"));
        metrics.put(HOMES_SOLD, homesSold(sales, zip.zcta(), window));
        metrics.put(SALE_PRICE_CHANGE, salePriceChange(sales, zip.zcta(), window));
        return feature;
    }

    /** A price figure of the newest month; INSUFFICIENT_DATA when the provider reports too few active listings. */
    private static MetricValueDTO askingFigure(Listings listings, String zip, ListingMonth month, BigDecimal figure,
            String unit, String what) {
        MetricValueDTO v = value(unit, listings.source());
        if (month == null) return noData(v, listings.missing().apply(zip));
        covers(v, month);
        if (figure == null) {
            return noData(v, listings.source() + " does not report the " + what + " of ZIP " + zip + " for "
                    + label(month.periodStart()));
        }
        v.setSampleSize(month.activeListings());
        String tooFew = tooFewListings(month.activeListings(), month.periodStart());
        return tooFew != null ? insufficient(v, tooFew) : available(v, figure);
    }

    private static MetricValueDTO activeListings(Listings listings, String zip, ListingMonth month) {
        MetricValueDTO v = value(COUNT, listings.source());
        if (month == null) return noData(v, listings.missing().apply(zip));
        covers(v, month);
        if (month.activeListings() == null) {
            return noData(v, listings.source() + " does not report the active listings of ZIP " + zip + " for "
                    + label(month.periodStart()));
        }
        return available(v, BigDecimal.valueOf(month.activeListings()));
    }

    /** Newest month's median asking price against the same month one year earlier, from the same provider. */
    private static MetricValueDTO priceChange(Listings listings, String zip, ListingMonth month) {
        MetricValueDTO v = value(PERCENT, listings.source());
        if (month == null) return noData(v, listings.missing().apply(zip));
        covers(v, month);
        if (month.medianAskingPrice() == null) {
            return noData(v, listings.source() + " does not report the median asking price of ZIP " + zip + " for "
                    + label(month.periodStart()));
        }
        v.setSampleSize(month.activeListings());
        String tooFew = tooFewListings(month.activeListings(), month.periodStart());
        if (tooFew != null) return insufficient(v, tooFew);

        LocalDate yearEarlier = month.periodStart().minusYears(1);
        v.setPreviousPeriodStart(yearEarlier);
        v.setPreviousPeriodEnd(YearMonth.from(yearEarlier).atEndOfMonth());
        if (month.previousPeriodStart() == null) {
            return insufficient(v, "No " + listings.source() + " listing figures for " + label(yearEarlier)
                    + " to compare " + label(month.periodStart()) + " with");
        }
        BigDecimal previous = month.previousMedianAskingPrice();
        if (previous == null) {
            return insufficient(v, listings.source() + " does not report the median asking price of ZIP " + zip
                    + " for " + label(yearEarlier));
        }
        v.setPreviousValue(previous);
        String previousTooFew = tooFewListings(month.previousActiveListings(), yearEarlier);
        if (previousTooFew != null) return insufficient(v, previousTooFew);
        if (previous.signum() <= 0) {
            return insufficient(v, "The median asking price of " + label(yearEarlier) + " is zero");
        }
        return available(v, month.medianAskingPrice().subtract(previous).multiply(HUNDRED)
                .divide(previous, 1, RoundingMode.HALF_UP));
    }

    /** The newest month's median rent; INSUFFICIENT_DATA when the provider reports too small a sample. */
    private static MetricValueDTO rent(Rents rents, String zip) {
        MetricValueDTO v = value(USD_PER_MONTH, rents.source());
        v.setRentType(rents.type());
        RentObservation observation = rents.observations().get(zip);
        if (observation == null) return noData(v, rents.missing().apply(zip));
        v.setPeriodStart(observation.periodStart());
        v.setPeriodEnd(observation.periodEnd());
        v.setSampleSize(observation.sampleCount());
        if (observation.sampleCount() != null && observation.sampleCount() < MIN_SAMPLE) {
            return insufficient(v, observation.sampleCount() + " listings, leases or survey units behind the median "
                    + "rent of " + label(observation.periodStart()) + ", at least " + MIN_SAMPLE + " are needed");
        }
        return available(v, observation.medianRent());
    }

    /**
     * Median rent x 12 / median asking price x 100; each part keeps its own period and provider, and the two months
     * may be at most {@link MapHeatmapService#MAX_YIELD_MONTHS_APART} apart. The checks run in the order of the area summary
     * (SCRUM-217): rent, price, months apart.
     */
    private static MetricValueDTO grossYield(MetricValueDTO price, MetricValueDTO rent) {
        MetricValueDTO v = value(PERCENT, price.getSource());
        v.setPeriodStart(price.getPeriodStart());
        v.setPeriodEnd(price.getPeriodEnd());
        v.setSampleSize(price.getSampleSize());
        v.setRentSource(rent.getSource());
        v.setRentType(rent.getRentType());
        v.setRentPeriodStart(rent.getPeriodStart());
        v.setRentPeriodEnd(rent.getPeriodEnd());
        if (MapHeatmapDTO.STATUS_NO_DATA.equals(rent.getStatus())) {
            return noData(v, "Needs the median rent: " + rent.getStatusReason());
        }
        if (MapHeatmapDTO.STATUS_NO_DATA.equals(price.getStatus())) {
            return noData(v, "Needs the median asking price: " + price.getStatusReason());
        }
        if (MapHeatmapDTO.STATUS_INSUFFICIENT_DATA.equals(rent.getStatus())) {
            return insufficient(v, "Needs the median rent: " + rent.getStatusReason());
        }
        if (MapHeatmapDTO.STATUS_INSUFFICIENT_DATA.equals(price.getStatus())) {
            return insufficient(v, "Needs the median asking price: " + price.getStatusReason());
        }
        long apart = Math.abs(ChronoUnit.MONTHS.between(YearMonth.from(rent.getPeriodStart()),
                YearMonth.from(price.getPeriodStart())));
        if (apart > MAX_YIELD_MONTHS_APART) {
            return insufficient(v, "The newest rent (" + label(rent.getPeriodStart()) + ") and the newest asking "
                    + "price (" + label(price.getPeriodStart()) + ") are " + apart + " months apart, at most "
                    + MAX_YIELD_MONTHS_APART + " are allowed");
        }
        if (price.getValue().signum() <= 0) return insufficient(v, "The median asking price is zero");
        return available(v, rent.getValue().multiply(TWELVE).multiply(HUNDRED)
                .divide(price.getValue(), 2, RoundingMode.HALF_UP));
    }

    /**
     * Why a listing figure of this month is not given: the provider reports fewer than MIN_SAMPLE active listings.
     * Null when it reports enough or no count at all (the provider's figure is then taken as is, as in SCRUM-135).
     */
    private static String tooFewListings(Integer active, LocalDate month) {
        if (active != null && active < MIN_SAMPLE) {
            return active + " active listings in " + label(month) + ", at least " + MIN_SAMPLE + " are needed";
        }
        return null;
    }

    // ---------------------------------------------------------------- sale values of one ZIP (SCRUM-221)

    /** A sale price figure of the window; INSUFFICIENT_DATA when the window has too few sales. */
    private static MetricValueDTO saleFigure(Sales sales, String zip, SaleWindow window, BigDecimal figure,
            String unit, String what) {
        MetricValueDTO v = value(unit, sales.source());
        if (window == null) return noData(v, sales.missing().apply(zip));
        covers(v, window);
        if (figure == null) {
            return noData(v, sales.source() + " does not report the " + what + " of ZIP " + zip + " for "
                    + window(window.periodStart(), window.periodEnd()));
        }
        v.setSampleSize(window.saleCount());
        String tooFew = tooFewSales(window);
        return tooFew != null ? insufficient(v, tooFew) : available(v, figure);
    }

    /** Qualified sales of the window: a count, given whatever its size. */
    private static MetricValueDTO homesSold(Sales sales, String zip, SaleWindow window) {
        MetricValueDTO v = value(COUNT, sales.source());
        if (window == null) return noData(v, sales.missing().apply(zip));
        covers(v, window);
        if (window.saleCount() == null) {
            return noData(v, sales.source() + " does not report the number of sales of ZIP " + zip + " for "
                    + window(window.periodStart(), window.periodEnd()));
        }
        return available(v, BigDecimal.valueOf(window.saleCount()));
    }

    /** The window's median sale price against the same 3 months one year earlier, from the same source. */
    private static MetricValueDTO salePriceChange(Sales sales, String zip, SaleWindow window) {
        MetricValueDTO v = value(PERCENT, sales.source());
        if (window == null) return noData(v, sales.missing().apply(zip));
        covers(v, window);
        if (window.medianSalePrice() == null) {
            return noData(v, sales.source() + " does not report the median sale price of ZIP " + zip + " for "
                    + window(window.periodStart(), window.periodEnd()));
        }
        v.setSampleSize(window.saleCount());
        String tooFew = tooFewSales(window);
        if (tooFew != null) return insufficient(v, tooFew);

        LocalDate previousStart = window.periodStart().minusYears(1);
        LocalDate previousEnd = YearMonth.from(window.periodEnd()).minusYears(1).atEndOfMonth();
        v.setPreviousPeriodStart(previousStart);
        v.setPreviousPeriodEnd(previousEnd);
        SaleWindow earlier = sales.previous().get(zip);
        if (earlier == null) {
            return insufficient(v, "No sale recorded by " + sales.source() + " for ZIP " + zip + " in "
                    + window(previousStart, previousEnd) + " to compare with");
        }
        BigDecimal previous = earlier.medianSalePrice();
        if (previous == null) {
            return insufficient(v, sales.source() + " does not report the median sale price of ZIP " + zip + " for "
                    + window(previousStart, previousEnd));
        }
        v.setPreviousValue(previous);
        String previousTooFew = tooFewSales(earlier);
        if (previousTooFew != null) return insufficient(v, previousTooFew);
        if (previous.signum() <= 0) {
            return insufficient(v, "The median sale price of " + window(previousStart, previousEnd) + " is zero");
        }
        return available(v, window.medianSalePrice().subtract(previous).multiply(HUNDRED)
                .divide(previous, 1, RoundingMode.HALF_UP));
    }

    /**
     * Why a sale figure of this window is not given: fewer than MIN_SAMPLE sales. Null when there are enough, or when
     * the source gives no count (its figure is then taken as is).
     */
    private static String tooFewSales(SaleWindow window) {
        Integer count = window.saleCount();
        if (count != null && count < MIN_SAMPLE) {
            return count + " sales in " + window(window.periodStart(), window.periodEnd()) + ", at least "
                    + MIN_SAMPLE + " are needed";
        }
        return null;
    }

    // ---------------------------------------------------------------- legend

    private static void addLegend(MapHeatmapDTO result) {
        for (MetricDefinitionDTO metric : METRICS) {
            List<BigDecimal> values = result.getFeatures().stream()
                    .map(feature -> feature.getMetrics().get(metric.getCode()))
                    .filter(v -> MapHeatmapDTO.STATUS_AVAILABLE.equals(v.getStatus()))
                    .map(MetricValueDTO::getValue)
                    .toList();
            result.getLegend().put(metric.getCode(), new LegendDTO(metric.getUnit(),
                    values.stream().min(Comparator.naturalOrder()).orElse(null),
                    values.stream().max(Comparator.naturalOrder()).orElse(null), values.size()));
        }
    }

    // ---------------------------------------------------------------- shared builders

    private static MetricValueDTO value(String unit, String source) {
        MetricValueDTO v = new MetricValueDTO();
        v.setUnit(unit);
        v.setSource(source);
        return v;
    }

    private static void covers(MetricValueDTO v, ListingMonth month) {
        v.setPeriodStart(month.periodStart());
        v.setPeriodEnd(month.periodEnd());
    }

    private static void covers(MetricValueDTO v, SaleWindow window) {
        v.setPeriodStart(window.periodStart());
        v.setPeriodEnd(window.periodEnd());
    }

    private static MetricValueDTO available(MetricValueDTO v, BigDecimal value) {
        v.setValue(value);
        v.setStatus(MapHeatmapDTO.STATUS_AVAILABLE);
        v.setStatusReason(null);
        return v;
    }

    private static MetricValueDTO insufficient(MetricValueDTO v, String reason) {
        v.setValue(null);
        v.setStatus(MapHeatmapDTO.STATUS_INSUFFICIENT_DATA);
        v.setStatusReason(reason);
        return v;
    }

    private static MetricValueDTO noData(MetricValueDTO v, String reason) {
        v.setValue(null);
        v.setStatus(MapHeatmapDTO.STATUS_NO_DATA);
        v.setStatusReason(reason);
        return v;
    }

    private static String label(LocalDate month) {
        return YearMonth.from(month).toString();
    }

    /** A sale window as {@code 2026-05..2026-07}. */
    private static String window(LocalDate start, LocalDate end) {
        return label(start) + ".." + label(end);
    }
}
