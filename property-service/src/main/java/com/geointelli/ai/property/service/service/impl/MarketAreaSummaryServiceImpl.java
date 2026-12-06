package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.geointelli.ai.property.service.dto.MarketAreaSummaryDTO;
import com.geointelli.ai.property.service.dto.MarketAreaSummaryDTO.AreaIndicatorDTO;
import com.geointelli.ai.property.service.dto.MarketAreaSummaryDTO.InputDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.IndicatorDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.OmittedMeasureDTO;
import com.geointelli.ai.property.service.entity.MarketEvidenceObservation;
import com.geointelli.ai.property.service.entity.MarketEvidenceType;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.entity.MarketObservationKind;
import com.geointelli.ai.property.service.entity.RentEvidenceObservation;
import com.geointelli.ai.property.service.entity.RentEvidenceType;
import com.geointelli.ai.property.service.entity.RentGeographyLevel;
import com.geointelli.ai.property.service.entity.RentObservationKind;
import com.geointelli.ai.property.service.entity.RentPeriod;
import com.geointelli.ai.property.service.repository.MarketEvidenceObservationRepository;
import com.geointelli.ai.property.service.repository.RentEvidenceObservationRepository;
import com.geointelli.ai.property.service.service.MarketAreaSummaryService;
import com.geointelli.ai.property.service.service.MarketInventoryDemandService;
import lombok.RequiredArgsConstructor;

/**
 * Computes the area summary of the map's analytics panel (SCRUM-217). The market observations of the 37 months
 * ending with the newest calendar month are read once and one provider is kept (the SCRUM-135 rule); the rent
 * observations of the 13 months ending with the newest month are read once and one provider and rent type are kept.
 * Every figure is the provider's own; a figure the provider did not give leaves the indicator NO_DATA instead of
 * counting it as zero. The liquidity indicators are those of SCRUM-135, asked from the same market provider.
 */
@Service
@RequiredArgsConstructor
public class MarketAreaSummaryServiceImpl implements MarketAreaSummaryService {

    private static final String PERCENT = "PERCENT";
    private static final String USD = "USD";
    private static final String USD_PER_MONTH = "USD_PER_MONTH";
    private static final String NEWEST_MONTH = "NEWEST_MONTH";
    private static final String YEAR_OVER_YEAR = "YEAR_OVER_YEAR";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal MONTHS_PER_YEAR = BigDecimal.valueOf(12);
    /** Precision of the intermediate volatility figures; only the result is rounded. */
    private static final MathContext MATH = MathContext.DECIMAL64;
    /** Months before the newest one the price indicators reach: the 3-year change and the 36-month volatility. */
    static final int PRICE_LOOKBACK_MONTHS = 36;
    /** Months before the newest one the rent indicators reach: the change over one year. */
    static final int RENT_LOOKBACK_MONTHS = 12;
    /** Rows read per page while looking for the newest month or reading a rent window. */
    private static final int PAGE_SIZE = 100;

    /** The SCRUM-135 indicators returned as the liquidity section, in this order. */
    static final List<String> LIQUIDITY_CODES =
            List.of("MEDIAN_DAYS_ON_MARKET", "MONTHS_OF_SUPPLY", "ABSORPTION_RATE", "PRICE_REDUCED_SHARE");

    /** Measures of the analytics panel that no agreed model or imported source supports; returned every time. */
    static final List<OmittedMeasureDTO> OMITTED = List.of(
            new OmittedMeasureDTO("INVESTMENT_GRADE", "Investment grade (A to F)",
                    "Needs a scoring model the team has agreed on, with its factors and their weights; no grade is "
                            + "published until then"),
            new OmittedMeasureDTO("APPRECIATION_PROBABILITY", "Appreciation probability",
                    "Needs a validated forecasting model of the area's prices; the measured price changes and "
                            + "volatility of priceTrend are the history such a model would start from"),
            new OmittedMeasureDTO("VOLATILITY_SCORE", "Volatility score (0 to 100)",
                    "A 0 to 100 score needs an agreed scale; the measured volatility (PRICE_VOLATILITY_12M and "
                            + "PRICE_VOLATILITY_36M) is returned instead"),
            new OmittedMeasureDTO("LIQUIDITY_SCORE", "Liquidity score (0 to 100)",
                    "A 0 to 100 score needs an agreed scale and weights; the measured liquidity indicators are "
                            + "returned instead"),
            new OmittedMeasureDTO("OCCUPANCY_RATE", "Occupancy rate",
                    "No rental vacancy or occupancy data is imported for areas"),
            new OmittedMeasureDTO("CASH_ON_CASH_RETURN", "Cash-on-cash return",
                    "Depends on the price, financing and expenses of one investment: it is computed per property by "
                            + "the investment calculations, not per area"));

    private final MarketEvidenceObservationRepository observations;
    private final RentEvidenceObservationRepository rents;
    private final MarketInventoryDemandService inventoryDemand;

    @Override
    @Transactional(readOnly = true)
    public MarketAreaSummaryDTO getAreaSummary(MarketGeographyLevel level, String code, String source,
            String rentSource) {
        // invalid input -> 400, with the same code rules as GET /api/market-evidence
        if (level == null) throw new IllegalArgumentException("level is required");
        String normalisedCode = MarketEvidenceQueryServiceImpl.normaliseCode(level, code);

        MarketAreaSummaryDTO result = new MarketAreaSummaryDTO();
        result.setGeographyLevel(level);
        result.setGeographyCode(normalisedCode);
        result.getOmittedMeasures().addAll(OMITTED);

        Prices prices = readPrices(result, level, normalisedCode, normaliseSource(source));
        Rents rentMonths = readRents(result, RentGeographyLevel.valueOf(level.name()), normalisedCode,
                normaliseSource(rentSource));

        result.getRental().addAll(List.of(medianRent(rentMonths), rentChange(rentMonths),
                grossYield(rentMonths, prices)));
        result.getPriceTrend().addAll(List.of(medianAskingPrice(prices), priceChange(prices, 1),
                priceChange(prices, 3), volatility(prices, 12, MIN_CHANGES_12M),
                volatility(prices, 36, MIN_CHANGES_36M)));
        addLiquidity(result, level, normalisedCode, prices.source());
        return result;
    }

    private static String normaliseSource(String source) {
        return source == null || source.isBlank() ? null : source.trim().toUpperCase(Locale.ROOT);
    }

    // ---------------------------------------------------------------- market evidence

    /**
     * The chosen provider's actual calendar-month listing (ASKING) observations, by month.
     *
     * @param noDataReason why there is nothing to compute from; null when a provider was chosen
     */
    private record Prices(String source, TreeMap<YearMonth, MarketEvidenceObservation> listings,
            String noDataReason) {
    }

    /** Whether the observation covers exactly one calendar month (the SCRUM-135 rule). */
    private static boolean isCalendarMonth(LocalDate start, LocalDate end) {
        return start.getDayOfMonth() == 1 && end.equals(YearMonth.from(start).atEndOfMonth());
    }

    /**
     * Reads the 37 months ending with the newest calendar month of the market, chooses the provider and fills the
     * provenance fields. When the provider's newest price is older than the market's newest month, the months its
     * 3-year change and 36-month volatility reach back to are read as well.
     */
    private Prices readPrices(MarketAreaSummaryDTO result, MarketGeographyLevel level, String code, String source) {
        String from = source != null ? " from " + source : "";
        Optional<YearMonth> newest = newestMarketMonth(level, code, source);
        if (newest.isEmpty()) {
            return new Prices(source, new TreeMap<>(), "No actual calendar-month market evidence has been imported "
                    + "for this market" + from + " (estimates and weekly, quarterly or yearly figures are not used)");
        }
        YearMonth first = newest.get().minusMonths(PRICE_LOOKBACK_MONTHS);
        List<MarketEvidenceObservation> rows = observations.findInPeriod(level, code, first.atDay(1),
                newest.get().atEndOfMonth());
        rows.stream().map(MarketEvidenceObservation::getGeographyName).filter(Objects::nonNull)
                .reduce((older, newer) -> newer).ifPresent(result::setGeographyName);

        Map<String, TreeSet<YearMonth>> monthsBySource = new LinkedHashMap<>();
        Set<String> actualSources = new TreeSet<>();
        for (MarketEvidenceObservation o : rows) {
            if (o.getObservationKind() != MarketObservationKind.ACTUAL) continue;
            actualSources.add(o.getSource());
            if (isCalendarMonth(o.getPeriodStart(), o.getPeriodEnd())) {
                monthsBySource.computeIfAbsent(o.getSource(), s -> new TreeSet<>()).add(YearMonth.from(o.getPeriodStart()));
            }
        }
        String chosen = source != null ? source : monthsBySource.entrySet().stream()
                .filter(e -> MarketInventoryDemandServiceImpl.choosableByDefault(e.getKey()))
                .max(Comparator.<Map.Entry<String, TreeSet<YearMonth>>>comparingInt(e -> e.getValue().size())
                        .thenComparing(Map.Entry::getKey, Comparator.reverseOrder()))
                .map(Map.Entry::getKey).orElse(null);
        result.setSource(chosen);
        actualSources.stream().filter(s -> !s.equals(chosen)).forEach(result.getOtherSources()::add);
        result.setEstimatesExcluded((int) rows.stream()
                .filter(o -> o.getObservationKind() == MarketObservationKind.ESTIMATE)
                .filter(o -> chosen == null || chosen.equals(o.getSource())).count());
        result.setNonMonthlyExcluded((int) rows.stream()
                .filter(o -> o.getObservationKind() == MarketObservationKind.ACTUAL)
                .filter(o -> !isCalendarMonth(o.getPeriodStart(), o.getPeriodEnd()))
                .filter(o -> chosen == null || chosen.equals(o.getSource())).count());
        if (chosen == null) {
            return new Prices(null, new TreeMap<>(), "No actual calendar-month market evidence for this market "
                    + "(estimates and weekly, quarterly or yearly figures are not used)");
        }

        TreeMap<YearMonth, MarketEvidenceObservation> listings = new TreeMap<>();
        addListings(listings, rows, chosen);
        MarketEvidenceObservation newestPrice = newest(listings, o -> o.getMedianAskingPrice() != null);
        if (newestPrice != null) {
            YearMonth reach = YearMonth.from(newestPrice.getPeriodStart()).minusMonths(PRICE_LOOKBACK_MONTHS);
            if (reach.isBefore(first)) {
                addListings(listings, observations.findInPeriod(level, code, reach.atDay(1),
                        first.minusMonths(1).atEndOfMonth()), chosen);
            }
        }
        return new Prices(chosen, listings, null);
    }

    /** Adds the provider's actual calendar-month listing observations, one per month. */
    private static void addListings(TreeMap<YearMonth, MarketEvidenceObservation> listings,
            List<MarketEvidenceObservation> rows, String source) {
        for (MarketEvidenceObservation o : rows) {
            if (o.getObservationKind() == MarketObservationKind.ACTUAL && source.equals(o.getSource())
                    && o.getEvidenceType() == MarketEvidenceType.ASKING
                    && isCalendarMonth(o.getPeriodStart(), o.getPeriodEnd())) {
                listings.putIfAbsent(YearMonth.from(o.getPeriodStart()), o);
            }
        }
    }

    /**
     * Newest calendar month with an actual observation of the market (of the provider, when given; otherwise of a
     * provider that may be chosen by default, see {@link MarketInventoryDemandServiceImpl#choosableByDefault}). The
     * rows come newest period first, so the first monthly actual one is the newest month.
     */
    private Optional<YearMonth> newestMarketMonth(MarketGeographyLevel level, String code, String source) {
        Pageable page = PageRequest.of(0, PAGE_SIZE);
        while (true) {
            Page<MarketEvidenceObservation> rows = observations.findMarket(level, code, null, source, null, null, page);
            for (MarketEvidenceObservation o : rows.getContent()) {
                if (o.getObservationKind() == MarketObservationKind.ACTUAL
                        && isCalendarMonth(o.getPeriodStart(), o.getPeriodEnd())
                        && (source != null || MarketInventoryDemandServiceImpl.choosableByDefault(o.getSource()))) {
                    return Optional.of(YearMonth.from(o.getPeriodStart()));
                }
            }
            if (!rows.hasNext()) return Optional.empty();
            page = rows.nextPageable();
        }
    }

    // ---------------------------------------------------------------- rent evidence

    /** One provider and rent type: their figures are never mixed with another's. */
    private record RentKey(String source, RentEvidenceType type) {
        @Override
        public String toString() {
            return source + " " + type;
        }
    }

    /**
     * The chosen provider's and rent type's usable monthly rents, by month.
     *
     * @param noDataReason why there is nothing to compute from; null when a provider was chosen
     */
    private record Rents(String source, RentEvidenceType type, TreeMap<YearMonth, RentEvidenceObservation> months,
            String noDataReason) {
    }

    /** An actual median rent per month, all home sizes together, covering exactly one calendar month. */
    private static boolean usableRent(RentEvidenceObservation o) {
        return o.getObservationKind() == RentObservationKind.ACTUAL && o.getRentPeriod() == RentPeriod.MONTHLY
                && o.getBedrooms() == null && o.getMedianRent() != null
                && isCalendarMonth(o.getPeriodStart(), o.getPeriodEnd());
    }

    /**
     * Reads the 13 months ending with the newest usable rent month, chooses the provider and rent type with the most
     * months (ties: ASKING first, then the source name), and adds the month one year before that pair's newest month
     * when it lies before the window.
     */
    private Rents readRents(MarketAreaSummaryDTO result, RentGeographyLevel level, String code, String source) {
        String from = source != null ? " from " + source : "";
        Optional<YearMonth> newest = newestRentMonth(level, code, source);
        if (newest.isEmpty()) {
            boolean any = rents.findGeography(level, code, null, source, null, null, null, PageRequest.of(0, 1))
                    .hasContent();
            return new Rents(source, null, new TreeMap<>(), any
                    ? "The rent evidence of this area" + from + " has no actual monthly median rent of all home "
                            + "sizes over one calendar month (estimates such as ACS 5-year figures, annual amounts "
                            + "and per-bedroom figures are not used)"
                    : "No rent evidence has been imported for this area" + from);
        }
        YearMonth first = newest.get().minusMonths(RENT_LOOKBACK_MONTHS);
        List<RentEvidenceObservation> rows = allRents(level, code, null, source, first.atDay(1),
                newest.get().atEndOfMonth());
        if (result.getGeographyName() == null) {
            // the rows come newest period first: keep the newest name
            rows.stream().map(RentEvidenceObservation::getGeographyName).filter(Objects::nonNull).findFirst()
                    .ifPresent(result::setGeographyName);
        }

        Map<RentKey, TreeMap<YearMonth, RentEvidenceObservation>> byPair = new HashMap<>();
        for (RentEvidenceObservation o : rows) {
            if (!usableRent(o)) continue;
            byPair.computeIfAbsent(new RentKey(o.getSource(), o.getEvidenceType()), k -> new TreeMap<>())
                    .putIfAbsent(YearMonth.from(o.getPeriodStart()), o);
        }
        RentKey chosen = byPair.entrySet().stream()
                .max(Comparator.<Map.Entry<RentKey, TreeMap<YearMonth, RentEvidenceObservation>>>comparingInt(
                                e -> e.getValue().size())
                        .thenComparing(e -> e.getKey().type() == RentEvidenceType.ASKING)
                        .thenComparing(e -> e.getKey().source(), Comparator.reverseOrder()))
                .map(Map.Entry::getKey).orElseThrow();
        result.setRentSource(chosen.source());
        result.setRentEvidenceType(chosen.type());
        byPair.keySet().stream().filter(k -> !k.equals(chosen)).map(RentKey::toString).sorted()
                .forEach(result.getOtherRentSources()::add);

        TreeMap<YearMonth, RentEvidenceObservation> months = new TreeMap<>(byPair.get(chosen));
        YearMonth yearEarlier = months.lastKey().minusMonths(12);
        if (yearEarlier.isBefore(first)) {
            allRents(level, code, chosen.type(), chosen.source(), yearEarlier.atDay(1), yearEarlier.atEndOfMonth())
                    .stream().filter(MarketAreaSummaryServiceImpl::usableRent)
                    .filter(o -> YearMonth.from(o.getPeriodStart()).equals(yearEarlier))
                    .findFirst().ifPresent(o -> months.put(yearEarlier, o));
        }
        return new Rents(chosen.source(), chosen.type(), months, null);
    }

    /** Newest calendar month with a usable rent (of the provider, when given); rows come newest period first. */
    private Optional<YearMonth> newestRentMonth(RentGeographyLevel level, String code, String source) {
        Pageable page = PageRequest.of(0, PAGE_SIZE);
        while (true) {
            Page<RentEvidenceObservation> rows = rents.findGeography(level, code, null, source, RentPeriod.MONTHLY,
                    null, null, page);
            for (RentEvidenceObservation o : rows.getContent()) {
                if (usableRent(o)) return Optional.of(YearMonth.from(o.getPeriodStart()));
            }
            if (!rows.hasNext()) return Optional.empty();
            page = rows.nextPageable();
        }
    }

    /** Every monthly rent row of the window, all pages. */
    private List<RentEvidenceObservation> allRents(RentGeographyLevel level, String code, RentEvidenceType type,
            String source, LocalDate from, LocalDate to) {
        List<RentEvidenceObservation> rows = new ArrayList<>();
        Pageable page = PageRequest.of(0, PAGE_SIZE);
        while (true) {
            Page<RentEvidenceObservation> part = rents.findGeography(level, code, type, source, RentPeriod.MONTHLY,
                    from, to, page);
            rows.addAll(part.getContent());
            if (!part.hasNext()) return rows;
            page = part.nextPageable();
        }
    }

    // ---------------------------------------------------------------- rental

    private static AreaIndicatorDTO medianRent(Rents r) {
        AreaIndicatorDTO i = indicator("MEDIAN_RENT", "Median rent", "Median rent per month of all home sizes in the "
                + "newest calendar month that has one, as the provider gives it: advertised (ASKING) or paid "
                + "(ACHIEVED) rent, see rentEvidenceType", USD_PER_MONTH, NEWEST_MONTH, r.source());
        if (r.noDataReason() != null) return noData(i, r.noDataReason());
        RentEvidenceObservation month = r.months().lastEntry().getValue();
        covers(i, month.getPeriodStart(), month.getPeriodEnd(), 1);
        if (thin(month)) return insufficient(i, thinRent(month));
        return available(i, month.getMedianRent());
    }

    private static AreaIndicatorDTO rentChange(Rents r) {
        AreaIndicatorDTO i = indicator("RENT_CHANGE", "Rent, change over one year", "Median rent of the newest month "
                + "compared with the same month one year earlier, same provider and rent type, in percent", PERCENT,
                YEAR_OVER_YEAR, r.source());
        if (r.noDataReason() != null) return noData(i, r.noDataReason());
        RentEvidenceObservation month = r.months().lastEntry().getValue();
        covers(i, month.getPeriodStart(), month.getPeriodEnd(), 1);
        YearMonth yearEarlier = YearMonth.from(month.getPeriodStart()).minusMonths(12);
        i.setPreviousPeriodStart(yearEarlier.atDay(1));
        i.setPreviousPeriodEnd(yearEarlier.atEndOfMonth());
        if (thin(month)) return insufficient(i, thinRent(month));
        RentEvidenceObservation previous = r.months().get(yearEarlier);
        if (previous == null) {
            return insufficient(i, "No median rent for " + yearEarlier + " from " + r.source() + " ("
                    + r.type() + ") to compare " + label(month.getPeriodStart()) + " with");
        }
        i.setObservations(2);
        i.setPreviousValue(previous.getMedianRent());
        if (thin(previous)) return insufficient(i, thinRent(previous));
        if (previous.getMedianRent().signum() <= 0) {
            return insufficient(i, "The median rent of " + yearEarlier + " is zero");
        }
        return available(i, change(month.getMedianRent(), previous.getMedianRent()));
    }

    /** Median rent x 12 / median asking price x 100, each from its newest month, both given as inputs. */
    private static AreaIndicatorDTO grossYield(Rents r, Prices p) {
        AreaIndicatorDTO i = indicator("GROSS_YIELD", "Estimated gross rental yield", "Median monthly rent x 12 "
                + "divided by the median asking price, times 100, each from its newest calendar month and at most "
                + MAX_YIELD_MONTHS_APART + " months apart: an estimate from two sources, before vacancy, expenses "
                + "and financing", PERCENT, NEWEST_MONTH, null);
        if (r.noDataReason() != null) return noData(i, "No rent: " + r.noDataReason());
        MarketEvidenceObservation price = newest(p.listings(), o -> o.getMedianAskingPrice() != null);
        if (price == null) return noData(i, "No median asking price: " + priceMissing(p));
        RentEvidenceObservation rent = r.months().lastEntry().getValue();
        i.setSource(r.source() + ", " + p.source());
        i.getInputs().add(new InputDTO("MEDIAN_RENT", rent.getMedianRent(), USD_PER_MONTH, rent.getPeriodStart(),
                rent.getPeriodEnd(), r.source()));
        i.getInputs().add(new InputDTO("MEDIAN_ASKING_PRICE", price.getMedianAskingPrice(), USD,
                price.getPeriodStart(), price.getPeriodEnd(), p.source()));
        i.setPeriodStart(rent.getPeriodStart().isBefore(price.getPeriodStart()) ? rent.getPeriodStart()
                : price.getPeriodStart());
        i.setPeriodEnd(rent.getPeriodEnd().isAfter(price.getPeriodEnd()) ? rent.getPeriodEnd() : price.getPeriodEnd());
        i.setObservations(2);
        if (thin(rent)) return insufficient(i, thinRent(rent));
        if (thin(price)) return insufficient(i, thinPrice(price));
        long apart = Math.abs(ChronoUnit.MONTHS.between(YearMonth.from(rent.getPeriodStart()),
                YearMonth.from(price.getPeriodStart())));
        if (apart > MAX_YIELD_MONTHS_APART) {
            return insufficient(i, "The newest rent (" + label(rent.getPeriodStart()) + ") and the newest asking "
                    + "price (" + label(price.getPeriodStart()) + ") are " + apart + " months apart, at most "
                    + MAX_YIELD_MONTHS_APART + " are allowed");
        }
        if (price.getMedianAskingPrice().signum() <= 0) {
            return insufficient(i, "The median asking price of " + label(price.getPeriodStart()) + " is zero");
        }
        return available(i, rent.getMedianRent().multiply(MONTHS_PER_YEAR).multiply(HUNDRED)
                .divide(price.getMedianAskingPrice(), 2, RoundingMode.HALF_UP));
    }

    // ---------------------------------------------------------------- price trend and volatility

    private static AreaIndicatorDTO medianAskingPrice(Prices p) {
        AreaIndicatorDTO i = indicator("MEDIAN_ASKING_PRICE", "Median asking price", "The provider's median asking "
                + "price of the homes offered for sale in the newest calendar month that has one", USD, NEWEST_MONTH,
                p.source());
        MarketEvidenceObservation month = newest(p.listings(), o -> o.getMedianAskingPrice() != null);
        if (month == null) return noData(i, priceMissing(p));
        covers(i, month.getPeriodStart(), month.getPeriodEnd(), 1);
        if (thin(month)) return insufficient(i, thinPrice(month));
        return available(i, month.getMedianAskingPrice());
    }

    /** Newest month's median asking price against the same month {@code years} years earlier, same provider. */
    private static AreaIndicatorDTO priceChange(Prices p, int years) {
        boolean oneYear = years == 1;
        AreaIndicatorDTO i = indicator(oneYear ? "ASKING_PRICE_CHANGE_1Y" : "ASKING_PRICE_CHANGE_3Y",
                "Median asking price, change over " + (oneYear ? "one year" : "three years"), "Median asking price "
                        + "of the newest month compared with the same month " + (oneYear ? "one year" : "three years")
                        + " earlier, same provider, in percent", PERCENT, oneYear ? YEAR_OVER_YEAR : "THREE_YEARS",
                p.source());
        MarketEvidenceObservation month = newest(p.listings(), o -> o.getMedianAskingPrice() != null);
        if (month == null) return noData(i, priceMissing(p));
        covers(i, month.getPeriodStart(), month.getPeriodEnd(), 1);
        YearMonth earlier = YearMonth.from(month.getPeriodStart()).minusYears(years);
        i.setPreviousPeriodStart(earlier.atDay(1));
        i.setPreviousPeriodEnd(earlier.atEndOfMonth());
        if (thin(month)) return insufficient(i, thinPrice(month));
        MarketEvidenceObservation previous = p.listings().get(earlier);
        if (previous == null || previous.getMedianAskingPrice() == null) {
            return insufficient(i, "No median asking price for " + earlier + " from " + p.source() + " to compare "
                    + label(month.getPeriodStart()) + " with");
        }
        i.setObservations(2);
        i.setPreviousValue(previous.getMedianAskingPrice());
        if (thin(previous)) return insufficient(i, thinPrice(previous));
        if (previous.getMedianAskingPrice().signum() <= 0) {
            return insufficient(i, "The median asking price of " + earlier + " is zero");
        }
        return available(i, change(month.getMedianAskingPrice(), previous.getMedianAskingPrice()));
    }

    /**
     * Sample standard deviation of the month-over-month % changes of the median asking price over the {@code months}
     * months up to the newest month with a price. A change counts only between two consecutive calendar months that
     * both have a usable price (behind at least MIN_SAMPLE active listings when the count is reported).
     */
    private static AreaIndicatorDTO volatility(Prices p, int months, int minChanges) {
        AreaIndicatorDTO i = indicator("PRICE_VOLATILITY_" + months + "M", "Price volatility, " + months + " months",
                "Sample standard deviation, in percentage points, of the month-over-month changes of the median asking "
                        + "price over the last " + months + " months up to the newest month with a price. A change "
                        + "counts only between two consecutive calendar months that both have a median asking price "
                        + "behind at least " + MarketInventoryDemandService.MIN_SAMPLE + " active listings (when "
                        + "reported); at least " + minChanges + " changes are needed",
                PERCENT, "TRAILING_" + months + "_MONTHS", p.source());
        MarketEvidenceObservation newest = newest(p.listings(), o -> o.getMedianAskingPrice() != null);
        if (newest == null) return noData(i, priceMissing(p));
        YearMonth last = YearMonth.from(newest.getPeriodStart());
        i.setPeriodStart(last.minusMonths(months).atDay(1));
        i.setPeriodEnd(last.atEndOfMonth());

        List<BigDecimal> changes = new ArrayList<>();
        for (int k = 0; k < months; k++) {
            YearMonth month = last.minusMonths(k);
            BigDecimal current = usablePrice(p, month);
            BigDecimal before = usablePrice(p, month.minusMonths(1));
            if (current != null && before != null && before.signum() > 0) {
                changes.add(current.subtract(before).multiply(HUNDRED).divide(before, MATH));
            }
        }
        i.setObservations(changes.size());
        if (changes.size() < minChanges) {
            return insufficient(i, changes.size() + " month-over-month changes in the " + months + " months up to "
                    + last + ", at least " + minChanges + " are needed");
        }
        return available(i, sampleStandardDeviation(changes).setScale(2, RoundingMode.HALF_UP));
    }

    /** Standard deviation with n - 1 in the denominator; {@code values} has at least two elements. */
    static BigDecimal sampleStandardDeviation(List<BigDecimal> values) {
        BigDecimal n = BigDecimal.valueOf(values.size());
        BigDecimal mean = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(n, MATH);
        BigDecimal squares = values.stream().map(v -> v.subtract(mean).pow(2, MATH))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return squares.divide(n.subtract(BigDecimal.ONE), MATH).sqrt(MATH);
    }

    /** The month's median asking price when the provider gives it behind enough listings; null otherwise. */
    private static BigDecimal usablePrice(Prices p, YearMonth month) {
        MarketEvidenceObservation o = p.listings().get(month);
        return o == null || o.getMedianAskingPrice() == null || thin(o) ? null : o.getMedianAskingPrice();
    }

    private static String priceMissing(Prices p) {
        if (p.noDataReason() != null) return p.noDataReason();
        if (p.listings().isEmpty()) {
            return "No actual listing (ASKING) observation from " + p.source() + " for this market";
        }
        return "The provider " + p.source() + " does not report median asking prices for this market";
    }

    // ---------------------------------------------------------------- liquidity

    /** The SCRUM-135 liquidity indicators, unchanged, asked from the market provider of the price indicators. */
    private void addLiquidity(MarketAreaSummaryDTO result, MarketGeographyLevel level, String code, String source) {
        MarketInventoryDemandDTO summary = inventoryDemand.getInventoryDemand(level, code, null, null, source);
        Map<String, IndicatorDTO> byCode = new HashMap<>();
        Stream.concat(summary.getInventory().stream(), summary.getDemand().stream())
                .forEach(i -> byCode.putIfAbsent(i.getCode(), i));
        LIQUIDITY_CODES.stream().map(byCode::get).filter(Objects::nonNull).forEach(result.getLiquidity()::add);
        if (result.getGeographyName() == null) result.setGeographyName(summary.getGeographyName());
    }

    // ---------------------------------------------------------------- shared builders

    /** A month's figure behind fewer than MIN_SAMPLE active listings, when the provider reports the count. */
    private static boolean thin(MarketEvidenceObservation o) {
        return o.getActiveListingCount() != null && o.getActiveListingCount() < MarketInventoryDemandService.MIN_SAMPLE;
    }

    /** A rent behind fewer than MIN_SAMPLE listings, leases or survey units, when the provider reports them. */
    private static boolean thin(RentEvidenceObservation o) {
        return o.getSampleCount() != null && o.getSampleCount() < MarketInventoryDemandService.MIN_SAMPLE;
    }

    private static String thinPrice(MarketEvidenceObservation o) {
        return o.getActiveListingCount() + " active listings in " + label(o.getPeriodStart()) + ", at least "
                + MarketInventoryDemandService.MIN_SAMPLE + " are needed";
    }

    private static String thinRent(RentEvidenceObservation o) {
        return o.getSampleCount() + " listings, leases or survey units behind the median rent of "
                + label(o.getPeriodStart()) + ", at least " + MarketInventoryDemandService.MIN_SAMPLE + " are needed";
    }

    private static MarketEvidenceObservation newest(TreeMap<YearMonth, MarketEvidenceObservation> months,
            Predicate<MarketEvidenceObservation> reports) {
        return months.descendingMap().values().stream().filter(reports).findFirst().orElse(null);
    }

    private static AreaIndicatorDTO indicator(String code, String name, String definition, String unit,
            String period, String source) {
        AreaIndicatorDTO i = new AreaIndicatorDTO();
        i.setCode(code);
        i.setName(name);
        i.setDefinition(definition);
        i.setUnit(unit);
        i.setPeriod(period);
        i.setSource(source);
        return i;
    }

    private static void covers(IndicatorDTO i, LocalDate start, LocalDate end, int observations) {
        i.setPeriodStart(start);
        i.setPeriodEnd(end);
        i.setObservations(observations);
    }

    private static AreaIndicatorDTO available(AreaIndicatorDTO i, BigDecimal value) {
        i.setValue(value);
        i.setStatus(MarketInventoryDemandDTO.STATUS_AVAILABLE);
        i.setStatusReason(null);
        return i;
    }

    private static AreaIndicatorDTO insufficient(AreaIndicatorDTO i, String reason) {
        i.setValue(null);
        i.setStatus(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        i.setStatusReason(reason);
        return i;
    }

    private static AreaIndicatorDTO noData(AreaIndicatorDTO i, String reason) {
        i.setValue(null);
        i.setStatus(MarketInventoryDemandDTO.STATUS_NO_DATA);
        i.setStatusReason(reason);
        return i;
    }

    private static BigDecimal change(BigDecimal newest, BigDecimal previous) {
        return newest.subtract(previous).multiply(HUNDRED).divide(previous, 1, RoundingMode.HALF_UP);
    }

    private static String label(LocalDate monthStart) {
        return YearMonth.from(monthStart).toString();
    }
}
